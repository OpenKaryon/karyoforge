package org.openkaryon.karyoforge.notebook.runtime;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/** Execution and input ownership shared by the local bridge and authenticated server kernels. */
public abstract class NotebookKernelSession implements AutoCloseable {
    protected final NotebookWidgetTransport widgets = new NotebookWidgetTransport();
    private volatile String activeRequest;
    private final AtomicReference<InputRequest> currentInput = new AtomicReference<>();

    public record WidgetEvent(String type, JsonObject data) {}

    public java.util.List<WidgetEvent> drainWidgets() { return widgets.drain(); }

    public boolean sendWidget(String request, String id, JsonObject data) throws IOException {
        if (isClosed() || !widgets.knows(id)) return false;
        var command = new JsonObject();
        command.addProperty("command", "widget");
        command.addProperty("request", request);
        command.addProperty("id", id);
        command.add("data", data);
        send(command);
        return true;
    }

    public record Execution(JsonArray outputs, Integer count, String status) {}

    public abstract void start() throws Exception;
    public abstract void abort();
    public abstract boolean isClosed();
    public abstract boolean hasOwnedProcesses();
    @Override public abstract void close();

    protected final boolean executionActive() { return activeRequest != null; }

    protected abstract JsonObject take(Duration timeout) throws Exception;
    protected abstract void send(JsonObject command) throws IOException;

    public Execution execute(String code) throws Exception { return execute(code, () -> {}); }

    public Execution execute(String code, Runnable submitted) throws Exception {
        return execute(code, submitted, ignored -> {}, input -> {
            throw new IllegalStateException("An input request needs an interactive notebook editor.");
        });
    }

    public Execution execute(String code, Runnable submitted,
                             java.util.function.Consumer<NotebookOutputBuffer> progress,
                             java.util.function.Consumer<InputRequest> input) throws Exception {
        String request = UUID.randomUUID().toString();
        activeRequest = request;
        var command = new JsonObject();
        command.addProperty("command", "execute");
        command.addProperty("request", request);
        command.addProperty("code", code);
        var buffer = new NotebookOutputBuffer();
        long size = 0;
        int received = 0;
        try {
            send(command);
            submitted.run();
            progress.accept(buffer);
            while (true) {
                JsonObject event = take(null);
                if (!event.has("request") || !request.equals(event.get("request").getAsString())) throw new IOException("Kernel returned an unrelated execution event.");
                size += event.toString().length();
                if (++received > 10_000 || size > 10 * 1024 * 1024) throw new IOException("Kernel output exceeds its execution transport bound.");
                switch (event.get("event").getAsString()) {
                    case "output", "display_update", "clear", "count" -> { buffer.accept(event); progress.accept(buffer); }
                    case "input" -> {
                        var prompt = new InputRequest(this, request, event.get("inputId").getAsString(),
                                event.get("prompt").getAsString(), event.get("password").getAsBoolean());
                        currentInput.set(prompt);
                        input.accept(prompt);
                    }
                    case "done" -> {
                        var count = event.get("count");
                        return new Execution(buffer.snapshot().outputs(), count == null || count.isJsonNull() ? null : count.getAsInt(), event.get("status").getAsString());
                    }
                    default -> throw new IOException("Unexpected kernel execution event.");
                }
            }
        } finally { activeRequest = null; currentInput.set(null); }
    }

    public static final class InputRequest {
        private final NotebookKernelSession owner;
        private final String request;
        private final String id;
        private final String prompt;
        private final boolean password;

        private InputRequest(NotebookKernelSession owner, String request, String id, String prompt, boolean password) {
            this.owner = owner; this.request = request; this.id = id; this.prompt = prompt; this.password = password;
        }
        public String prompt() { return prompt; }
        public boolean password() { return password; }
        public boolean isPending() { return !owner.isClosed() && request.equals(owner.activeRequest) && owner.currentInput.get() == this; }

        /** The response travels only to kernel stdin. It is never logged or stored by the bridge. */
        public boolean reply(char[] value) throws IOException {
            try {
                if (value.length > 65_536) throw new IOException("Notebook input exceeds 65,536 characters.");
                if (!isPending() || !owner.currentInput.compareAndSet(this, null)) return false;
                var command = new JsonObject();
                command.addProperty("command", "input");
                command.addProperty("request", request);
                command.addProperty("inputId", id);
                command.addProperty("value", new String(value));
                owner.send(command);
                return true;
            } finally { java.util.Arrays.fill(value, (char) 0); }
        }
    }

    public void interrupt() throws IOException {
        currentInput.set(null);
        var command = new JsonObject();
        command.addProperty("command", "interrupt");
        send(command);
    }

}
