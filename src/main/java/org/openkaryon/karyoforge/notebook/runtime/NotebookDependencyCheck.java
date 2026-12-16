package org.openkaryon.karyoforge.notebook.runtime;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Explicit, bounded metadata-only probe; close cancels only this operation's process. */
public final class NotebookDependencyCheck implements AutoCloseable {
    public static final Duration PROBE_TIMEOUT = Duration.ofMinutes(1);
    private static final int OUTPUT_LIMIT = 65_536;
    private static final String SCRIPT = """
            import importlib.util, importlib.metadata, json, sys
            packages = {}
            for name in ('jupyter_client', 'ipykernel'):
                try:
                    packages[name] = importlib.metadata.version(name) if importlib.util.find_spec(name) else None
                except (ImportError, ValueError, importlib.metadata.PackageNotFoundError):
                    packages[name] = None
            print(json.dumps({'python': sys.executable, 'version': sys.version.split()[0], 'packages': packages}))
            """;
    private final java.util.Map<Long, OwnedHandle> children = new java.util.HashMap<>();
    private Process process;
    private boolean closed;

    public record Result(String python, String version, String client, String kernel) {
        public boolean ready() { return ready(false); }
        public boolean ready(boolean registered) { return client != null && (registered || kernel != null); }
        public String summary() { return summary(false); }
        public String summary(boolean registered) {
            if (ready(registered)) {
                return "Dependencies ready: Python " + version + ", jupyter_client " + client
                        + (registered ? "." : ", ipykernel " + kernel + ".");
            }
            var missing = new ArrayList<String>();
            if (client == null) missing.add("jupyter_client");
            if (!registered && kernel == null) missing.add("ipykernel");
            return "Missing " + String.join(", ", missing) + ". Install into the selected interpreter, then check again.";
        }
    }

    public Result run(Path python, Path directory, Duration timeout) throws Exception {
        return inspect(capture(command(python, directory, List.of("-I", "-c", SCRIPT)), timeout));
    }

    public List<NotebookKernelSpec> discover(Path python, Path directory, Duration timeout) throws Exception {
        Path script = Files.createTempFile("karyoforge-kernel-discovery-", ".py");
        try (var source = LocalNotebookKernel.class.getResourceAsStream("/notebook/kernel_bridge.py")) {
            if (source == null) throw new IOException("The notebook kernel bridge resource is missing.");
            Files.copy(source, script, StandardCopyOption.REPLACE_EXISTING);
            return inspectSpecs(capture(command(python, directory,
                    List.of("-I", "-u", script.toString(), "--discover"), true), timeout));
        } finally {
            Files.deleteIfExists(script);
        }
    }

    static List<NotebookKernelSpec> inspectSpecs(String text) throws IOException {
        try {
            var items = JsonParser.parseString(text).getAsJsonArray();
            if (items.size() > 128) throw new IllegalArgumentException();
            var result = new ArrayList<NotebookKernelSpec>();
            var names = new java.util.HashSet<String>();
            for (var entry : items) {
                var item = entry.getAsJsonObject();
                String name = string(item, "name", 128);
                if (!NotebookKernelSpec.validName(name) || !names.add(name)) throw new IllegalArgumentException();
                result.add(new NotebookKernelSpec(name, string(item, "display", 240), string(item, "language", 80)));
            }
            return List.copyOf(result);
        } catch (RuntimeException failure) {
            throw new IOException("Python returned an invalid local kernelspec list.", failure);
        }
    }

    private static String string(JsonObject item, String key, int limit) {
        var value = item.getAsJsonPrimitive(key);
        if (!value.isString()) throw new IllegalArgumentException();
        var text = value.getAsString();
        if (text.codePointCount(0, text.length()) > limit || text.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException();
        }
        return text;
    }

    static Result inspect(String text) throws IOException {
        try {
            JsonObject json = JsonParser.parseString(text).getAsJsonObject();
            JsonObject packages = json.getAsJsonObject("packages");
            return new Result(json.get("python").getAsString(), json.get("version").getAsString(),
                    version(packages, "jupyter_client"), version(packages, "ipykernel"));
        } catch (RuntimeException failure) { throw new IOException("Python returned an invalid dependency report.", failure); }
    }

    private static String version(JsonObject packages, String name) {
        var value = packages.get(name);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    // Windows CreateProcess rejects a working directory of 259 UTF-16 units
    // even when the file system and the interpreter support longer paths.
    static boolean needsShortLaunchPath(Path directory) {
        return java.io.File.separatorChar == '\\' && directory.toAbsolutePath().toString().length() >= 259;
    }

    static ProcessBuilder command(Path python, Path directory, List<String> arguments) {
        return command(python, directory, arguments, false);
    }

    static ProcessBuilder command(Path python, Path directory, List<String> arguments, boolean registered) {
        var argv = new ArrayList<String>();
        argv.add(python.toString());
        argv.addAll(arguments);
        // The metadata probes use -I and inspect only the selected interpreter.
        // The kernel itself restores the notebook directory before loading IPython.
        var launch = needsShortLaunchPath(directory) ? Path.of(System.getProperty("java.io.tmpdir")) : directory;
        var builder = new ProcessBuilder(argv).directory(launch.toFile());
        var environment = builder.environment();
        environment.clear();
        var allowed = new ArrayList<>(List.of("SystemRoot", "WINDIR", "TEMP", "TMP", "PATH", "PATHEXT"));
        if (registered) {
            allowed.addAll(List.of("HOME", "USERPROFILE", "APPDATA", "LOCALAPPDATA", "XDG_DATA_HOME",
                    "XDG_DATA_DIRS", "JUPYTER_PATH", "JUPYTER_DATA_DIR"));
        }
        for (String name : allowed) {
            String value = System.getenv(name);
            if (value != null) environment.put(name, value);
        }
        environment.put("PYTHONNOUSERSITE", "1");
        environment.put("PYTHONUNBUFFERED", "1");
        environment.put("PYTHONIOENCODING", "utf-8");
        return builder;
    }

    String capture(ProcessBuilder builder, Duration timeout) throws Exception {
        Process owned;
        synchronized (this) {
            if (closed || process != null) throw new IOException("Dependency check was cancelled or already started.");
            owned = process = builder.start();
        }
        var stdout = drain(owned.getInputStream());
        var stderr = drain(owned.getErrorStream());
        long deadline = System.nanoTime() + timeout.toNanos();
        try {
            while (true) {
                synchronized (this) {
                    owned.descendants().forEach(handle -> children.putIfAbsent(handle.pid(), new OwnedHandle(handle)));
                }
                if (owned.waitFor(25, TimeUnit.MILLISECONDS)) break;
                synchronized (this) { if (closed) throw new IOException("Dependency check cancelled."); }
                if (stdout.isCompletedExceptionally() || stderr.isCompletedExceptionally()) throw new IOException("Dependency check exceeded its output bound.");
                if (System.nanoTime() >= deadline) throw new IOException("Dependency check timed out.");
            }
            String output = captured(stdout);
            String errors = captured(stderr);
            synchronized (this) { if (closed) throw new IOException("Dependency check cancelled."); }
            if (owned.exitValue() != 0) throw new IOException("Dependency check failed (exit " + owned.exitValue() + "): " + errors);
            return output;
        } finally {
            close();
            owned.waitFor(2, TimeUnit.SECONDS);
        }
    }

    private static String captured(CompletableFuture<String> result) throws Exception {
        try { return result.get(2, TimeUnit.SECONDS); }
        catch (java.util.concurrent.ExecutionException failure) {
            throw new IOException("Dependency check exceeded its output bound or failed to read output.", failure);
        }
    }

    private static CompletableFuture<String> drain(InputStream stream) {
        var result = new CompletableFuture<String>();
        // On JDK 21 a blocking Windows process pipe can pin a carrier thread.
        Thread.ofPlatform().daemon(true).name("notebook-dependency-output").start(() -> {
            try (stream; var bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = stream.read(buffer)) >= 0) {
                    if (bytes.size() + count > OUTPUT_LIMIT) throw new IOException("Dependency output limit exceeded.");
                    bytes.write(buffer, 0, count);
                }
                result.complete(bytes.toString(StandardCharsets.UTF_8));
            } catch (IOException failure) { result.completeExceptionally(failure); }
        });
        return result;
    }

    @Override public synchronized void close() {
        closed = true;
        if (process != null && process.isAlive()) {
            // Capture identities while the parent is owned; never search by executable name.
            process.descendants().forEach(handle -> children.putIfAbsent(handle.pid(), new OwnedHandle(handle)));
            process.destroyForcibly();
        }
        for (var child : children.values()) child.stop();
    }

    private record OwnedHandle(ProcessHandle handle, Instant started) {
        OwnedHandle(ProcessHandle handle) { this(handle, handle.info().startInstant().orElse(null)); }
        void stop() {
            if (started != null && handle.info().startInstant().filter(started::equals).isPresent()) handle.destroyForcibly();
        }
    }
}
