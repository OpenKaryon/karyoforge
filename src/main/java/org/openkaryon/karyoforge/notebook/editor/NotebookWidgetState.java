package org.openkaryon.karyoforge.notebook.editor;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.openkaryon.karyoforge.notebook.runtime.NotebookKernelSession;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** EDT-confined nbformat widget state. Loaded models are passive until announced by a live kernel. */
final class NotebookWidgetState {
    static final String VIEW_MIME = "application/vnd.jupyter.widget-view+json";
    static final String STATE_MIME = "application/vnd.jupyter.widget-state+json";
    static final String MODEL_PREFIX = "IPY_MODEL_";
    private static final int MAX_MODELS = 512;
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private final Map<String, Model> models = new LinkedHashMap<>();
    private final Set<String> observed = new LinkedHashSet<>();
    private int size;
    private boolean changed;

    static final class Model {
        final JsonObject state;
        final JsonArray buffers;
        final Map<String, Integer> displays;
        final boolean live;
        final boolean clearOnNext;
        final int bytes;

        Model(JsonObject state, JsonArray buffers, Map<String, Integer> displays, boolean live, boolean clearOnNext) {
            this.state = state;
            this.buffers = buffers;
            this.displays = displays;
            this.live = live;
            this.clearOnNext = clearOnNext;
            bytes = state.toString().getBytes(StandardCharsets.UTF_8).length
                    + buffers.toString().getBytes(StandardCharsets.UTF_8).length;
        }
    }

    Model model(String id) { return models.get(id); }
    boolean hasChanges() { return changed; }
    void saved() { changed = false; }

    void load(JsonObject metadata) {
        models.clear();
        observed.clear();
        size = 0;
        changed = false;
        var state = object(object(object(metadata, "widgets"), STATE_MIME), "state");
        for (var entry : state.entrySet()) {
            if (models.size() >= MAX_MODELS) break;
            if (!entry.getValue().isJsonObject() || !validId(entry.getKey())) continue;
            var model = entry.getValue().getAsJsonObject();
            var traits = object(model, "state").deepCopy();
            for (String property : new String[]{"model_name", "model_module", "model_module_version"}) {
                if (model.has(property)) traits.add("_" + property, model.get(property));
            }
            var loaded = new Model(traits, array(model, "buffers"), Map.of(), false, false);
            if (loaded.bytes <= MAX_BYTES - size) {
                models.put(entry.getKey(), loaded);
                size += loaded.bytes;
            }
        }
    }

    boolean disconnect() {
        boolean wasLive = false;
        for (var entry : models.entrySet()) {
            var model = entry.getValue();
            if (model.live) {
                entry.setValue(new Model(model.state, model.buffers, Map.of(), false, false));
                wasLive = true;
            }
        }
        return wasLive;
    }

    boolean accept(NotebookKernelSession.WidgetEvent event) {
        if (event.type().equals("output") || event.type().equals("clear") || event.type().equals("display_update")) {
            return capture(event.type(), event.data());
        }
        var content = object(event.data(), "content");
        String id = string(content, "comm_id");
        if (!validId(id)) return false;
        var previous = models.get(id);
        if (event.type().equals("comm_close")) {
            if (previous == null || !previous.live) return false;
            models.put(id, new Model(previous.state, previous.buffers, Map.of(), false, false));
            return true;
        }
        if (!event.type().equals("comm_open") && !event.type().equals("comm_msg")) return false;
        var data = object(content, "data");
        var incoming = data.get("state");
        if (incoming == null || !incoming.isJsonObject()) return false;
        if (previous == null && models.size() >= MAX_MODELS) throw limit();
        var update = incoming.getAsJsonObject();
        var traits = previous == null ? new JsonObject() : previous.state.deepCopy();
        update.entrySet().forEach(entry -> traits.add(entry.getKey(), entry.getValue()));
        var parts = array(event.data(), "buffers");
        var paths = array(data, "buffer_paths");
        if (parts.size() != paths.size() || parts.size() > 512) throw new IllegalArgumentException("Invalid widget binary buffers.");
        var buffers = new JsonArray();
        if (previous != null) {
            for (var part : previous.buffers) {
                var path = part.isJsonObject() ? array(part.getAsJsonObject(), "path") : new JsonArray();
                if (!validPath(path) || !update.has(path.get(0).getAsString()) && !paths.contains(path)) buffers.add(part);
            }
        }
        for (int index = 0; index < parts.size(); index++) {
            if (!paths.get(index).isJsonArray() || !validPath(paths.get(index).getAsJsonArray())
                    || !parts.get(index).isJsonPrimitive() || !parts.get(index).getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("Invalid widget binary buffer path.");
            }
            var buffer = new JsonObject();
            buffer.addProperty("encoding", "base64");
            buffer.add("path", paths.get(index));
            buffer.add("data", parts.get(index));
            buffers.add(buffer);
        }
        var replacement = new Model(traits, buffers,
                previous == null || !previous.live || update.has("outputs") ? Map.of() : previous.displays,
                true, previous != null && previous.live && !update.has("outputs") && previous.clearOnNext);
        replace(id, previous, replacement);
        observed.add(id);
        if (previous == null || !traits.equals(previous.state) || !buffers.equals(previous.buffers)) changed = true;
        return true;
    }

    private boolean capture(String type, JsonObject data) {
        String parent = string(data, "parent");
        if (parent.isEmpty()) return false;
        var incoming = object(data, "output");
        var replacements = new LinkedHashMap<String, Model>();
        int total = size;
        for (var entry : models.entrySet()) {
            Model model = entry.getValue();
            if (!model.live || !"OutputModel".equals(string(model.state, "_model_name"))
                    || !parent.equals(string(model.state, "msg_id"))) continue;
            var output = array(model.state, "outputs").deepCopy();
            var displays = new LinkedHashMap<>(model.displays);
            boolean wait = model.clearOnNext;
            if (type.equals("clear")) {
                wait = flag(incoming, "wait");
                if (!wait) { output = new JsonArray(); displays.clear(); }
            } else {
                if (wait) { output = new JsonArray(); displays.clear(); wait = false; }
                String display = string(object(incoming, "transient"), "display_id");
                if (display.isEmpty()) display = string(incoming, "displayId");
                if (type.equals("display_update") || "update_display_data".equals(string(incoming, "output_type"))) {
                    Integer index = displays.get(display);
                    if (index == null || index >= output.size()) continue;
                    var saved = output.get(index).getAsJsonObject();
                    saved.add("data", object(incoming, "data"));
                    saved.add("metadata", object(incoming, "metadata"));
                } else {
                    if (output.size() >= 1000) throw limit();
                    var saved = incoming.deepCopy();
                    saved.remove("transient");
                    saved.remove("displayId");
                    var last = output.isEmpty() || !output.get(output.size() - 1).isJsonObject()
                            ? new JsonObject() : output.get(output.size() - 1).getAsJsonObject();
                    if ("stream".equals(string(saved, "output_type")) && "stream".equals(string(last, "output_type"))
                            && string(saved, "name").equals(string(last, "name"))) {
                        last.addProperty("text", text(last.get("text")) + text(saved.get("text")));
                    } else {
                        if (!display.isEmpty()) displays.put(display, output.size());
                        output.add(saved);
                    }
                }
            }
            var traits = model.state.deepCopy();
            traits.add("outputs", output);
            var replacement = new Model(traits, model.buffers, displays, true, wait);
            total += replacement.bytes - model.bytes;
            if (total > MAX_BYTES) throw limit();
            replacements.put(entry.getKey(), replacement);
        }
        if (replacements.isEmpty()) return false;
        models.putAll(replacements);
        size = total;
        changed = true;
        return true;
    }

    boolean live(String id) {
        Model model = models.get(id);
        return model != null && model.live && !flag(model.state, "disabled");
    }

    /** Preserve the original envelopes and update only models reachable from notebook output views. */
    JsonObject metadata(JsonObject metadata, Iterable<JsonArray> outputs) {
        var widgets = object(metadata, "widgets");
        var payload = object(widgets, STATE_MIME);
        var saved = object(payload, "state");
        Set<String> included = new LinkedHashSet<>();
        boolean updated = false;
        var pending = new ArrayDeque<String>();
        for (var cell : outputs) {
            for (var value : cell) {
                if (value.isJsonObject()) {
                    String id = viewId(object(value.getAsJsonObject(), "data"));
                    if (validId(id) && pending.size() < MAX_MODELS) pending.add(id);
                }
            }
        }
        while (!pending.isEmpty() && included.size() < MAX_MODELS) {
            String id = pending.removeFirst();
            var model = models.get(id);
            if (model == null || !included.add(id)) continue;
            collectReferences(model.state, pending, 0);
            if (!observed.contains(id)) continue;
            updated = true;
            var envelope = object(saved, id);
            for (String property : new String[]{"model_name", "model_module", "model_module_version"}) {
                envelope.addProperty(property, string(model.state, "_" + property));
            }
            var traits = model.state.deepCopy();
            if ("OutputModel".equals(string(traits, "_model_name")) && traits.has("msg_id")) traits.addProperty("msg_id", "");
            envelope.add("state", traits);
            if (!model.buffers.isEmpty()) envelope.add("buffers", model.buffers.deepCopy());
            else if (envelope.has("buffers") && envelope.get("buffers").isJsonArray()) envelope.remove("buffers");
            saved.add(id, envelope);
        }
        if (updated) {
            if (!payload.has("version_major")) payload.addProperty("version_major", 2);
            if (!payload.has("version_minor")) payload.addProperty("version_minor", 0);
            payload.add("state", saved);
            widgets.add(STATE_MIME, payload);
            metadata.add("widgets", widgets);
        }
        return metadata;
    }

    private static void collectReferences(JsonElement value, ArrayDeque<String> found, int depth) {
        if (depth > 32 || found.size() >= MAX_MODELS) return;
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            String reference = value.getAsString();
            if (reference.startsWith(MODEL_PREFIX)) {
                String id = reference.substring(MODEL_PREFIX.length());
                if (validId(id)) found.add(id);
            }
        } else if (value.isJsonArray()) {
            for (var child : value.getAsJsonArray()) collectReferences(child, found, depth + 1);
        } else if (value.isJsonObject()) {
            for (var child : value.getAsJsonObject().entrySet()) collectReferences(child.getValue(), found, depth + 1);
        }
    }

    private void replace(String id, Model old, Model replacement) {
        int total = size - (old == null ? 0 : old.bytes) + replacement.bytes;
        if (total > MAX_BYTES) throw limit();
        models.put(id, replacement);
        size = total;
    }

    private static boolean validPath(JsonArray path) {
        if (path.isEmpty() || path.size() > 32) return false;
        for (var segment : path) {
            if (!segment.isJsonPrimitive() || segment.getAsJsonPrimitive().isBoolean()
                    || segment.getAsString().length() > 512) return false;
        }
        return true;
    }

    private static IllegalArgumentException limit() {
        return new IllegalArgumentException("Widget state exceeded its preview limits. The previous state was kept.");
    }

    static boolean containsView(JsonArray outputs) {
        for (var output : outputs) {
            if (output.isJsonObject() && !viewId(object(output.getAsJsonObject(), "data")).isEmpty()) return true;
        }
        return false;
    }

    static String viewId(JsonObject data) { return string(object(data, VIEW_MIME), "model_id"); }
    static boolean validId(String id) { return id.matches("[A-Za-z0-9_-]{1,200}"); }
    static JsonObject object(JsonObject parent, String key) {
        var value = parent.get(key);
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
    }

    static JsonArray array(JsonObject parent, String key) {
        var value = parent.get(key);
        return value != null && value.isJsonArray() ? value.getAsJsonArray() : new JsonArray();
    }

    static String string(JsonObject parent, String key) {
        var value = parent.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : "";
    }

    static boolean flag(JsonObject parent, String key) {
        var value = parent.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() && value.getAsBoolean();
    }

    static String text(JsonElement value) {
        if (value == null) return "";
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) return value.getAsString();
        if (!value.isJsonArray()) return "";
        var text = new StringBuilder();
        for (var part : value.getAsJsonArray()) {
            if (part.isJsonPrimitive() && part.getAsJsonPrimitive().isString()) text.append(part.getAsString());
        }
        return text.toString();
    }
}
