package org.openkaryon.karyoforge.notebook.runtime;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Routes widget traffic in IOPub order without blocking either the kernel reader or the EDT. */
final class NotebookWidgetTransport {
    static final String TARGET = "jupyter.widget";
    private static final int MAX_MODELS = 512;
    private static final int MAX_EVENT_BYTES = 8 * 1024 * 1024;
    private final Map<String, String> outputParents = new HashMap<>();
    private final Set<String> outputModels = new HashSet<>();
    private final ArrayDeque<NotebookKernelSession.WidgetEvent> events = new ArrayDeque<>();
    private int pendingBytes;
    private boolean limited;
    private String completedRequest = "";

    synchronized boolean knows(String id) { return outputParents.containsKey(id); }

    synchronized void acceptComm(String type, JsonObject content, JsonArray buffers, boolean mayOpen) {
        String id = string(content, "comm_id");
        if (!id.matches("[A-Za-z0-9_-]{1,200}")) return;
        if ("comm_open".equals(type)) {
            if (!mayOpen || !TARGET.equals(string(content, "target_name"))) return;
            if (!knows(id) && outputParents.size() >= MAX_MODELS) {
                limited = true;
                return;
            }
            outputParents.put(id, "");
        } else if (!knows(id)) return;
        if ("comm_close".equals(type)) {
            outputParents.remove(id);
            outputModels.remove(id);
        } else {
            var state = object(object(content, "data"), "state");
            if ("OutputModel".equals(string(state, "_model_name"))
                    && "@jupyter-widgets/output".equals(string(state, "_model_module"))) outputModels.add(id);
            if (outputModels.contains(id) && state.has("msg_id")) outputParents.put(id, string(state, "msg_id"));
        }
        var event = new JsonObject();
        event.add("content", content);
        event.add("buffers", buffers);
        publish(type, event);
    }

    synchronized boolean captures(String parent) { return !parent.isEmpty() && outputParents.containsValue(parent); }

    synchronized boolean capture(String parent, String type, JsonObject output) {
        if (!captures(parent)) return false;
        var event = new JsonObject();
        event.addProperty("parent", parent);
        event.add("output", output);
        publish(type, event);
        return true;
    }

    synchronized void limit() { limited = true; }

    synchronized void complete(String request) { completedRequest = request; }

    synchronized List<NotebookKernelSession.WidgetEvent> drain() {
        var result = new ArrayList<>(events);
        events.clear();
        pendingBytes = 0;
        if (limited) {
            result.add(new NotebookKernelSession.WidgetEvent("limited", new JsonObject()));
            limited = false;
        }
        if (!completedRequest.isEmpty()) {
            var done = new JsonObject();
            done.addProperty("request", completedRequest);
            result.add(new NotebookKernelSession.WidgetEvent("done", done));
            completedRequest = "";
        }
        return result;
    }

    private void publish(String type, JsonObject event) {
        int bytes = event.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        if (events.size() >= 256 || bytes > MAX_EVENT_BYTES - pendingBytes) {
            limited = true;
            return;
        }
        pendingBytes += bytes;
        events.addLast(new NotebookKernelSession.WidgetEvent(type, event));
    }

    static JsonObject object(JsonObject parent, String key) {
        var value = parent.get(key);
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
    }

    static String string(JsonObject parent, String key) {
        var value = parent.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : "";
    }
}
