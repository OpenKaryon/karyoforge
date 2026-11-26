package org.openkaryon.karyoforge.notebook.runtime;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/** A single authenticated server session. Only kernels created here are deleted on close. */
public final class RemoteNotebookKernel extends NotebookKernelSession implements WebSocket.Listener {
    private static final int MAX_FRAME = JupyterWebSocketCodec.MAX_FRAME_BYTES;
    private final JupyterConnection connection;
    private final JupyterServerClient client;
    private final String sessionId = UUID.randomUUID().toString();
    private final String infoId = UUID.randomUUID().toString();
    private final String widgetDiscoveryId = UUID.randomUUID().toString();
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final ArrayBlockingQueue<JsonObject> events = new ArrayBlockingQueue<>(64);
    private final StringBuilder text = new StringBuilder();
    private final ByteArrayOutputStream binary = new ByteArrayOutputStream();
    private volatile boolean closed;
    private volatile WebSocket channels;
    private volatile String failure;
    private CompletableFuture<String> allocation;
    private CompletableFuture<Void> disposal;
    private CompletableFuture<?> writes = CompletableFuture.completedFuture(null);
    private String serverKernelId;
    private Request request;
    private String widgetRequest = "";
    private boolean widgetRunning;
    private boolean widgetStopping;

    private static final class Request {
        final String id;
        boolean running;
        boolean idle;
        JsonObject reply;
        JsonObject inputParent;
        int outputCount;
        int outputSize;
        boolean limited;

        Request(String id) { this.id = id; }
    }

    public RemoteNotebookKernel(JupyterConnection connection) {
        this.connection = connection;
        client = new JupyterServerClient(connection);
    }

    @Override public void start() throws Exception {
        synchronized (this) {
            if (closed || allocation != null) throw new IOException("Jupyter startup was cancelled or already attempted.");
            if (connection.ownsKernel()) {
                var configuration = new JsonObject();
                configuration.addProperty("name", connection.kernelName());
                if (!connection.serverPath().isEmpty()) configuration.addProperty("path", connection.serverPath());
                allocation = client.json("POST", "api/kernels", configuration)
                        .thenApply(RemoteNotebookKernel::responseKernelId);
            } else {
                String id = connection.existingKernelId();
                allocation = client.json("GET", "api/kernels/" + id, null).thenApply(model -> {
                    if (!id.equals(responseKernelId(model))) throw new IllegalArgumentException("Unexpected Jupyter kernel ID.");
                    return id;
                });
            }
            allocation.thenCompose(id -> {
                synchronized (this) {
                    serverKernelId = id;
                    if (closed) return CompletableFuture.completedFuture(null);
                }
                URI http = client.endpoint("api/kernels/" + id + "/channels?session_id=" + sessionId);
                var socket = client.http().newWebSocketBuilder().connectTimeout(Duration.ofSeconds(25));
                if (!connection.token().isEmpty()) socket.header("Authorization", "token " + connection.token());
                return socket.buildAsync(URI.create((http.getScheme().equals("https") ? "wss" : "ws")
                        + http.toString().substring(http.getScheme().length())), this);
            }).whenComplete((socket, error) -> {
                if (error != null) {
                    if (allocation.isCompletedExceptionally()) {
                        Throwable cause = error;
                        while (cause.getCause() != null && cause instanceof java.util.concurrent.CompletionException) cause = cause.getCause();
                        String message = cause instanceof IOException && cause.getMessage().startsWith("Jupyter request rejected")
                                ? cause.getMessage() : "Jupyter kernel request failed. Check the server, credentials and TLS trust.";
                        fail(message);
                    } else fail("Could not open authenticated Jupyter channels. Check the server, proxy and TLS trust.");
                }
            });
        }
        try {
            ready.get(75, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException error) {
            throw new IOException(failure == null ? "Jupyter kernel startup was cancelled." : failure, error);
        } catch (java.util.concurrent.TimeoutException error) {
            close();
            throw new IOException("The Jupyter kernel did not answer its startup handshake.", error);
        }
    }

    private static String responseKernelId(JsonObject model) {
        return JupyterConnection.kernelId(string(model, "id"));
    }

    @Override public synchronized void onOpen(WebSocket webSocket) {
        if (closed) { webSocket.abort(); return; }
        channels = webSocket;
        webSocket.request(1);
        write("shell", "kernel_info_request", infoId, new JsonObject(), null);
    }

    @Override public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
        try {
            if (text.length() + (long) data.length() > MAX_FRAME) throw new IllegalArgumentException();
            text.append(data);
            if (last) {
                String frame = text.toString();
                text.setLength(0);
                receive(JupyterJson.parse(frame).getAsJsonObject());
            }
        } catch (RuntimeException malformed) { fail("Jupyter returned a malformed or oversized channel message."); }
        if (!closed) socket.request(1);
        return CompletableFuture.completedFuture(null);
    }

    @Override public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer data, boolean last) {
        try {
            if (binary.size() + (long) data.remaining() > MAX_FRAME) throw new IllegalArgumentException();
            byte[] part = new byte[data.remaining()];
            data.get(part);
            binary.writeBytes(part);
            if (last) {
                var frame = binary.toByteArray();
                binary.reset();
                receive(JupyterWebSocketCodec.decode(frame));
            }
        } catch (RuntimeException malformed) { fail("Jupyter returned a malformed or oversized binary channel message."); }
        if (!closed) socket.request(1);
        return CompletableFuture.completedFuture(null);
    }

    @Override public CompletionStage<?> onClose(WebSocket socket, int code, String message) {
        fail("Jupyter channels closed.");
        return CompletableFuture.completedFuture(null);
    }

    @Override public void onError(WebSocket socket, Throwable error) { fail("Jupyter channels failed."); }

    private synchronized void receive(JsonObject message) {
        if (closed) return;
        var header = object(message, "header");
        var parent = object(message, "parent_header");
        String channel = string(message, "channel");
        String parentId = string(parent, "msg_id");
        String parentSession = string(parent, "session");
        boolean ownParent = sessionId.equals(parentSession);
        String type = string(header, "msg_type");
        var content = object(message, "content");
        if ("iopub".equals(channel) && (type.equals("comm_open") || type.equals("comm_msg") || type.equals("comm_close"))) {
            var buffers = message.get("buffers");
            widgets.acceptComm(type, content, buffers != null && buffers.isJsonArray() ? buffers.getAsJsonArray() : new JsonArray(),
                    ownParent && (request != null && request.id.equals(parentId) || !widgetRequest.isEmpty() && widgetRequest.equals(parentId)));
            return;
        }
        if (!ownParent) return;
        if (infoId.equals(parentId) && "shell".equals(channel) && "kernel_info_reply".equals(type)) {
            if (!connection.ownsKernel()) {
                var discovery = new JsonObject();
                discovery.addProperty("target_name", NotebookWidgetTransport.TARGET);
                write("shell", "comm_info_request", widgetDiscoveryId, discovery, null);
            }
            ready.complete(null);
            return;
        }
        if (widgetDiscoveryId.equals(parentId) && "shell".equals(channel) && "comm_info_reply".equals(type)) {
            requestWidgetState(object(content, "comms"));
            return;
        }
        if ("iopub".equals(channel) && !widgetRequest.isEmpty() && widgetRequest.equals(parentId)) {
            if ("status".equals(type)) {
                String state = string(content, "execution_state");
                if ("busy".equals(state)) {
                    widgetRunning = true;
                    if (widgetStopping) client.json("POST", "api/kernels/" + serverKernelId + "/interrupt", null);
                } else if ("idle".equals(state)) {
                    widgets.complete(widgetRequest);
                    widgetRequest = "";
                    widgetRunning = widgetStopping = false;
                }
            } else captureWidgetOutput(parentId, type, content);
            return;
        }
        Request active = request;
        if (active == null || !active.id.equals(parentId)) return;
        if ("shell".equals(channel) && "execute_reply".equals(type)) {
            active.reply = content;
        } else if ("stdin".equals(channel) && "input_request".equals(type)) {
            active.inputParent = header.deepCopy();
            var event = event(active, "input");
            event.addProperty("inputId", string(header, "msg_id"));
            String prompt = string(content, "prompt");
            event.addProperty("prompt", prompt.substring(0, Math.min(prompt.length(), 2048)));
            var password = content.get("password");
            event.addProperty("password", password != null && password.isJsonPrimitive() && password.getAsBoolean());
            enqueue(event);
        } else if ("iopub".equals(channel)) {
            if ("status".equals(type)) {
                String state = string(content, "execution_state");
                if ("busy".equals(state)) active.running = true;
                if ("idle".equals(state)) { active.idle = true; active.running = false; }
            } else if ("execute_input".equals(type)) {
                active.running = true;
                var count = content.get("execution_count");
                if (count != null && !count.isJsonNull()) {
                    var event = event(active, "count");
                    event.add("count", count);
                    enqueue(event);
                }
            } else {
                if (!captureWidgetOutput(parentId, type, content)) output(active, type, content);
            }
        }
        if (active.idle && active.reply != null) {
            var event = event(active, "done");
            var count = active.reply.get("execution_count");
            if (count != null) event.add("count", count);
            String status = string(active.reply, "status");
            event.addProperty("status", status.isEmpty() ? "error" : status);
            request = null;
            enqueue(event);
        }
    }

    private void requestWidgetState(JsonObject comms) {
        int remaining = 512;
        for (var entry : comms.entrySet()) {
            if (remaining-- == 0) { widgets.limit(); break; }
            String id = entry.getKey();
            if (!id.matches("[A-Za-z0-9_-]{1,200}") || !entry.getValue().isJsonObject()
                    || !NotebookWidgetTransport.TARGET.equals(string(entry.getValue().getAsJsonObject(), "target_name"))) continue;
            var opened = new JsonObject();
            opened.addProperty("comm_id", id);
            opened.addProperty("target_name", NotebookWidgetTransport.TARGET);
            widgets.acceptComm("comm_open", opened, new JsonArray(), true);
            var data = new JsonObject();
            data.addProperty("method", "request_state");
            writeWidget(UUID.randomUUID().toString(), id, data);
        }
    }

    private boolean captureWidgetOutput(String parent, String type, JsonObject content) {
        if (!widgets.captures(parent)) return false;
        if ("clear_output".equals(type)) return widgets.capture(parent, "clear", content);
        if (!java.util.Set.of("stream", "display_data", "execute_result", "error", "update_display_data").contains(type)) return false;
        var output = content.deepCopy();
        output.addProperty("output_type", type);
        return widgets.capture(parent, "output", output);
    }

    private void writeWidget(String request, String id, JsonObject data) {
        var content = new JsonObject();
        content.addProperty("comm_id", id);
        content.add("data", data);
        write("shell", "comm_msg", request, content, null);
    }

    private void output(Request active, String type, JsonObject content) {
        JsonObject event;
        if ("clear_output".equals(type)) {
            event = event(active, "clear");
            if (content.has("wait")) event.add("wait", content.get("wait"));
        } else if ("update_display_data".equals(type)) {
            String displayId = string(object(content, "transient"), "display_id");
            if (displayId.isEmpty()) return;
            event = event(active, "display_update");
            event.addProperty("displayId", displayId);
            event.add("data", object(content, "data"));
            event.add("metadata", object(content, "metadata"));
        } else {
            var output = new JsonObject();
            output.addProperty("output_type", type);
            switch (type) {
                case "stream" -> {
                    output.addProperty("name", "stderr".equals(string(content, "name")) ? "stderr" : "stdout");
                    output.addProperty("text", string(content, "text"));
                }
                case "display_data", "execute_result" -> {
                    output.add("data", object(content, "data"));
                    output.add("metadata", object(content, "metadata"));
                    if ("execute_result".equals(type) && content.has("execution_count")) {
                        output.add("execution_count", content.get("execution_count"));
                    }
                }
                case "error" -> {
                    output.addProperty("ename", string(content, "ename"));
                    output.addProperty("evalue", string(content, "evalue"));
                    var trace = content.get("traceback");
                    output.add("traceback", trace != null && trace.isJsonArray() ? trace : new com.google.gson.JsonArray());
                }
                default -> { return; }
            }
            event = event(active, "output");
            event.add("output", output);
            String displayId = string(object(content, "transient"), "display_id");
            if (!displayId.isEmpty()) event.addProperty("displayId", displayId);
        }
        if (active.limited) return;
        active.outputSize += event.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        if (++active.outputCount <= 1000 && active.outputSize <= 8 * 1024 * 1024) enqueue(event);
        else {
            active.limited = true;
            var warning = event(active, "output");
            var output = new JsonObject();
            output.addProperty("output_type", "stream");
            output.addProperty("name", "stderr");
            output.addProperty("text", "[Further Jupyter output exceeded the notebook limit.]\n");
            warning.add("output", output);
            enqueue(warning);
        }
    }

    private static JsonObject event(Request request, String kind) {
        var event = new JsonObject();
        event.addProperty("event", kind);
        event.addProperty("request", request.id);
        return event;
    }

    private void enqueue(JsonObject event) {
        if (!events.offer(event)) fail("Jupyter produced too many pending events.");
    }

    @Override protected JsonObject take(Duration timeout) throws Exception {
        while (!closed) {
            var event = events.poll(100, TimeUnit.MILLISECONDS);
            if (event != null) return event;
        }
        throw new IOException(failure == null ? "The Jupyter session was closed." : failure);
    }

    @Override protected void send(JsonObject command) throws IOException {
        String kind = string(command, "command");
        String interruptId = null;
        synchronized (this) {
            if (closed || channels == null) throw new IOException("The Jupyter session is closed.");
            switch (kind) {
                case "execute" -> {
                    if (request != null || !widgetRequest.isEmpty()) throw new IOException("A Jupyter cell or widget callback is already running.");
                    request = new Request(string(command, "request"));
                    var content = new JsonObject();
                    content.addProperty("code", string(command, "code"));
                    content.addProperty("silent", false);
                    content.addProperty("store_history", true);
                    content.add("user_expressions", new JsonObject());
                    content.addProperty("allow_stdin", true);
                    content.addProperty("stop_on_error", true);
                    write("shell", "execute_request", request.id, content, null);
                }
                case "input" -> {
                    if (request == null || !request.id.equals(string(command, "request")) || request.inputParent == null
                            || !string(request.inputParent, "msg_id").equals(string(command, "inputId"))) return;
                    var content = new JsonObject();
                    content.addProperty("value", string(command, "value"));
                    write("stdin", "input_reply", UUID.randomUUID().toString(), content, request.inputParent);
                    request.inputParent = null;
                }
                case "widget" -> {
                    if (request != null || !widgetRequest.isEmpty()) throw new IOException("A Jupyter cell or widget callback is already running.");
                    widgetRequest = string(command, "request");
                    widgetRunning = widgetStopping = false;
                    writeWidget(widgetRequest, string(command, "id"), object(command, "data"));
                }
                case "interrupt" -> {
                    if (request != null) request.inputParent = null;
                    if (request != null && (connection.ownsKernel() || request.running)) interruptId = serverKernelId;
                    if (!widgetRequest.isEmpty()) {
                        if (widgetRunning) interruptId = serverKernelId;
                        else widgetStopping = true;
                    }
                }
                default -> throw new IOException("Unexpected Jupyter command.");
            }
        }
        if (interruptId != null) {
            try { client.json("POST", "api/kernels/" + interruptId + "/interrupt", null).get(5, TimeUnit.SECONDS); }
            catch (Exception error) { throw new IOException("Jupyter did not accept the interrupt.", error); }
        }
    }

    private void write(String channel, String type, String id, JsonObject content, JsonObject parent) {
        var header = new JsonObject();
        header.addProperty("msg_id", id);
        header.addProperty("username", "karyoforge");
        header.addProperty("session", sessionId);
        header.addProperty("date", Instant.now().toString());
        header.addProperty("msg_type", type);
        header.addProperty("version", "5.3");
        var frame = new JsonObject();
        frame.add("header", header);
        frame.add("parent_header", parent == null ? new JsonObject() : parent);
        var metadata = new JsonObject();
        if ("comm_msg".equals(type)) metadata.addProperty("version", "2.1.0");
        frame.add("metadata", metadata);
        frame.add("content", content);
        frame.addProperty("channel", channel);
        frame.add("buffers", new com.google.gson.JsonArray());
        var socket = channels;
        writes = writes.thenCompose(ignored -> socket.sendText(frame.toString(), true)).orTimeout(15, TimeUnit.SECONDS);
        writes.whenComplete((ignored, error) -> { if (error != null) fail("Could not send a Jupyter channel message."); });
    }

    private synchronized void fail(String message) {
        if (closed) return;
        failure = message;
        close();
    }

    @Override public boolean isClosed() { return closed; }
    @Override public synchronized boolean hasOwnedProcesses() { return allocation != null && (disposal == null || !disposal.isDone()); }
    @Override public void abort() { close(); }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        ready.completeExceptionally(new IOException(failure == null ? "The Jupyter session was closed." : failure));
        boolean interruptBeforeDetach = !connection.ownsKernel() && (request != null && request.running || widgetRunning);
        if (channels != null) channels.abort();
        events.clear();
        request = null;
        var allocated = allocation == null ? CompletableFuture.<String>completedFuture(null) : allocation;
        disposal = allocated.handle((id, error) -> error == null ? id : null).thenCompose(id -> {
            if (id == null) return CompletableFuture.completedFuture(null);
            if (connection.ownsKernel()) return client.json("DELETE", "api/kernels/" + id, null).thenAccept(ignored -> {});
            if (interruptBeforeDetach) return client.json("POST", "api/kernels/" + id + "/interrupt", null).thenAccept(ignored -> {});
            return CompletableFuture.completedFuture(null);
        });
        disposal.whenComplete((ignored, error) -> {
            client.close();
            if (error != null) System.getLogger(RemoteNotebookKernel.class.getName()).log(System.Logger.Level.WARNING,
                    "Jupyter did not confirm session cleanup. The kernel or cell may still be running.");
        });
    }

    private static JsonObject object(JsonObject parent, String name) {
        var value = parent.get(name);
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
    }

    private static String string(JsonObject parent, String name) {
        var value = parent.get(name);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : "";
    }
}
