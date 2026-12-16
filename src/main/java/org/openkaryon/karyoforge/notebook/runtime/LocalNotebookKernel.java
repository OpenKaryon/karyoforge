package org.openkaryon.karyoforge.notebook.runtime;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedInputStream;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/** One owned local kernel and bounded stdio transport. Blocking calls run off the IDE EDT. */
public final class LocalNotebookKernel extends NotebookKernelSession {
    private static final int MAX_FRAME = 16 * 1024 * 1024;
    private final Path python;
    private final Path directory;
    private final String specName;
    private final String token = UUID.randomUUID().toString();
    private final ArrayBlockingQueue<JsonObject> events = new ArrayBlockingQueue<>(64);
    private final ConcurrentHashMap<Long, Identity> children = new ConcurrentHashMap<>();
    private final Object outputLock = new Object();
    private volatile boolean closed;
    private volatile boolean ready;
    private volatile String widgetRequest;
    private volatile Thread observer;
    private volatile Process process;
    private volatile Path temporary;
    private BufferedWriter writer;
    private volatile String diagnostics = "";

    private record Identity(ProcessHandle handle, Instant started) {
        Identity(ProcessHandle handle) { this(handle, handle.info().startInstant().orElse(null)); }
        boolean alive() { return started != null && handle.isAlive() && handle.info().startInstant().filter(started::equals).isPresent(); }
        void stop() { if (alive()) handle.destroyForcibly(); }
    }

    public LocalNotebookKernel(Path python, Path directory) { this(python, directory, ""); }

    public LocalNotebookKernel(Path python, Path directory, String specName) {
        if (!specName.isEmpty() && !NotebookKernelSpec.validName(specName)) {
            throw new IllegalArgumentException("Invalid local kernelspec name.");
        }
        this.python = python;
        this.directory = directory;
        this.specName = specName;
    }

    public void start() throws Exception {
        synchronized (this) {
            if (closed || process != null) throw new IOException("Kernel startup cancelled or already attempted.");
            temporary = Files.createTempDirectory("karyoforge-notebook-").toAbsolutePath().normalize();
            Path script = temporary.resolve("bridge.py");
            try (var source = LocalNotebookKernel.class.getResourceAsStream("/notebook/kernel_bridge.py")) {
                if (source == null) throw new IOException("The notebook kernel bridge resource is missing.");
                Files.copy(source, script);
            }
            var launch = directory;
            var arguments = new java.util.ArrayList<>(List.of("-I", "-u", script.toString(), token, temporary.toString(), specName));
            if (NotebookDependencyCheck.needsShortLaunchPath(directory)) {
                if (NotebookDependencyCheck.needsShortLaunchPath(temporary)) {
                    throw new IOException("Windows needs a shorter temporary directory to launch the notebook kernel.");
                }
                launch = temporary;
                arguments.add(directory.toAbsolutePath().toString());
            }
            process = NotebookDependencyCheck.command(python, launch, arguments, !specName.isEmpty()).start();
            writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
        }
        // Java 21 process pipes can pin carriers for the lifetime of a blocking read.
        // Two dedicated daemon readers leave virtual execution and cleanup workers runnable.
        Thread.ofPlatform().daemon(true).name("notebook-kernel-events").start(this::readEvents);
        Thread.ofPlatform().daemon(true).name("notebook-kernel-diagnostics").start(this::readDiagnostics);
        observer = Thread.ofVirtual().name("notebook-owned-processes").start(this::watchChildren);
        JsonObject ready = take(Duration.ofMinutes(3));
        if (!"ready".equals(ready.get("event").getAsString())) throw new IOException("The local kernel did not become ready.");
        this.ready = true;
    }

    // On Windows a descendants() call can walk the entire system process table.
    // Keep observing idle sessions for children launched by background Python threads.
    private void watchChildren() {
        while (process.isAlive() && !Thread.currentThread().isInterrupted()) {
            observeChildren();
            boolean idle = ready && !closed && !executionActive() && widgetRequest == null;
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(idle ? 1000 : 25));
        }
    }

    public void abort() {
        Process owned = process;
        if (owned != null && owned.isAlive()) { observeChildren(); owned.destroyForcibly(); }
        for (var child : children.values()) child.stop();
        close();
    }

    @Override protected JsonObject take(Duration timeout) throws Exception {
        long deadline = timeout == null ? Long.MAX_VALUE : System.nanoTime() + timeout.toNanos();
        while (!closed) {
            JsonObject event = events.poll(100, TimeUnit.MILLISECONDS);
            if (event != null) {
                if ("fatal".equals(event.get("event").getAsString())) throw new IOException(event.get("message").getAsString());
                return event;
            }
            if (!process.isAlive()) throw new IOException("The owned kernel bridge exited. " + diagnostics);
            if (System.nanoTime() > deadline) throw new IOException("Local kernel startup timed out.");
        }
        throw new IOException("The local kernel session was closed.");
    }

    @Override protected void send(JsonObject command) throws IOException {
        if (closed) throw new IOException("The local kernel session is closed.");
        command.addProperty("protocol", 1);
        command.addProperty("token", token);
        String frame = command.toString();
        if (frame.length() > MAX_FRAME) throw new IOException("Notebook command exceeds its transport bound.");
        synchronized (outputLock) {
            boolean widget = "widget".equals(command.get("command").getAsString());
            if (widget) widgetRequest = command.get("request").getAsString();
            LockSupport.unpark(observer);
            try {
                writer.write(frame);
                writer.newLine();
                writer.flush();
            } catch (IOException failure) {
                if (widget) widgetRequest = null;
                throw failure;
            }
        }
    }

    private void readEvents() {
        try (var input = new BufferedInputStream(process.getInputStream())) {
            while (!closed) {
                var bytes = new ByteArrayOutputStream();
                int value;
                while ((value = input.read()) != -1 && value != '\n') {
                    if (bytes.size() >= MAX_FRAME) throw new IOException("Kernel event exceeds its frame bound.");
                    bytes.write(value);
                }
                if (value == -1) throw new IOException("The kernel event channel closed. " + diagnostics);
                String frame = bytes.toString(StandardCharsets.UTF_8);
                checkDepth(frame);
                var event = JsonParser.parseString(frame).getAsJsonObject();
                if (event.get("protocol").getAsInt() != 1 || !token.equals(event.get("token").getAsString()))
                    throw new IOException("Invalid kernel protocol identity.");
                if ("widget".equals(NotebookWidgetTransport.string(event, "event"))) {
                    String type = NotebookWidgetTransport.string(event, "type");
                    if ("done".equals(type)) {
                        String request = NotebookWidgetTransport.string(event, "request");
                        if (request.equals(widgetRequest)) widgetRequest = null;
                        widgets.complete(request);
                    } else if ("limited".equals(type)) widgets.limit();
                    else if (type.startsWith("comm_")) {
                        var buffers = event.get("buffers");
                        widgets.acceptComm(type, NotebookWidgetTransport.object(event, "content"),
                                buffers != null && buffers.isJsonArray() ? buffers.getAsJsonArray() : new com.google.gson.JsonArray(), true);
                    } else {
                        widgets.capture(NotebookWidgetTransport.string(event, "parent"), type,
                                NotebookWidgetTransport.object(event, "payload"));
                    }
                    continue;
                }
                String parent = NotebookWidgetTransport.string(event, "parent");
                if (!parent.isEmpty()) {
                    String type = NotebookWidgetTransport.string(event, "event");
                    if (widgets.capture(parent, type, "output".equals(type) ? NotebookWidgetTransport.object(event, "output") : event)) continue;
                    event.remove("parent");
                }
                while (!closed && !events.offer(event, 100, TimeUnit.MILLISECONDS)) { /* bounded backpressure */ }
            }
        } catch (Exception failure) {
            var event = new JsonObject();
            event.addProperty("event", "fatal");
            event.addProperty("message", "Kernel communication failed: " + failure.getMessage());
            events.clear();
            events.offer(event);
        }
    }

    private static void checkDepth(String frame) throws IOException {
        boolean quoted = false, escaped = false;
        int depth = 0;
        for (int index = 0; index < frame.length(); index++) {
            char character = frame.charAt(index);
            if (quoted) {
                if (escaped) escaped = false;
                else if (character == '\\') escaped = true;
                else if (character == '"') quoted = false;
            } else if (character == '"') quoted = true;
            else if (character == '{' || character == '[') { if (++depth > 128) throw new IOException("Kernel frame nesting exceeds its bound."); }
            else if (character == '}' || character == ']') depth--;
        }
    }

    private void readDiagnostics() {
        try (var reader = new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8)) {
            char[] buffer = new char[2048];
            int count;
            while ((count = reader.read(buffer)) != -1) {
                String combined = diagnostics + new String(buffer, 0, count);
                diagnostics = combined.substring(Math.max(0, combined.length() - 8192));
            }
        } catch (IOException ignored) { /* Closing the owned process closes its pipes. */ }
    }

    private void observeChildren() {
        process.descendants().forEach(handle -> children.compute(handle.pid(), (pid, previous) ->
                previous != null && previous.handle().equals(handle) && previous.started() != null
                        ? previous : new Identity(handle)));
    }

    public boolean isClosed() { return closed; }
    public boolean hasOwnedProcesses() { return process != null && process.isAlive() || children.values().stream().anyMatch(Identity::alive); }
    public Path runtimeDirectory() { return temporary; }

    @Override public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
        }
        LockSupport.unpark(observer);
        Thread.ofVirtual().name("notebook-kernel-shutdown").start(() -> {
            try {
                // Capture recently launched children while the bridge can still identify them.
                if (process != null && process.isAlive()) observeChildren();
                synchronized (outputLock) {
                    if (writer != null) {
                        var shutdown = new JsonObject();
                        shutdown.addProperty("protocol", 1);
                        shutdown.addProperty("token", token);
                        shutdown.addProperty("command", "shutdown");
                        writer.write(shutdown.toString()); writer.newLine(); writer.flush();
                    }
                }
            } catch (IOException ignored) { /* The bridge may already have exited. */ }
        });
        Thread.ofVirtual().name("notebook-kernel-cleanup").start(() -> {
            try {
                Process owned = process;
                if (owned != null) {
                    if (!owned.waitFor(2500, TimeUnit.MILLISECONDS)) { observeChildren(); owned.destroyForcibly(); }
                    for (var child : children.values()) child.stop();
                    owned.waitFor(2, TimeUnit.SECONDS);
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                    while (hasOwnedProcesses() && System.nanoTime() < deadline) Thread.sleep(25);
                }
                cleanupRuntime();
            } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        });
    }

    private void cleanupRuntime() throws InterruptedException {
        Path root = temporary;
        if (root == null) return;
        // On Windows a terminated kernel can briefly retain its SQLite history handles.
        // Retry only our private session directory, never the notebook working directory.
        for (int attempt = 0; attempt < 20; attempt++) {
            if (hasOwnedProcesses()) {
                Thread.sleep(100);
                continue;
            }
            if (Files.notExists(root)) return;
            try {
                List<Path> paths;
                try (var entries = Files.walk(root)) {
                    paths = entries.sorted(Comparator.reverseOrder()).toList();
                }
                for (Path path : paths) {
                    if (!path.toAbsolutePath().normalize().startsWith(root)) return;
                    Files.deleteIfExists(path);
                }
                return;
            } catch (IOException | java.io.UncheckedIOException transientFailure) {
                Thread.sleep(100);
            }
        }
    }
}
