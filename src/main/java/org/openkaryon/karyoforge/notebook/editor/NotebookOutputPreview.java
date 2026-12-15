package org.openkaryon.karyoforge.notebook.editor;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.swing.*;
import java.awt.BorderLayout;

/** Passive, bounded native rendering. Rich markup is always treated as data. */
final class NotebookOutputPreview {
    static final int MAX_TEXT = 200_000;
    private int imagesRemaining = 4;

    void reserveImages(int used) { imagesRemaining = Math.max(0, imagesRemaining - used); }
    int remainingImages() { return imagesRemaining; }

    JComponent create(JsonArray outputs) { return create(outputs, ignored -> null, null); }

    JComponent create(JsonArray outputs, java.util.function.Function<String, JComponent> widget,
                      NotebookPreviewQueue.Group group) {
        var panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        var budget = new TextBudget();
        int count = Math.min(outputs.size(), 50);
        for (int index = 0; index < count; index++) {
            var item = outputs.get(index);
            if (!item.isJsonObject()) continue;
            JsonObject output = item.getAsJsonObject();
            String type = NotebookWidgetState.string(output, "output_type");
            switch (type) {
                case "stream" -> addText(panel, output.get("text"), budget);
                case "error" -> {
                    addText(panel, output.get("ename"), budget);
                    addText(panel, output.get("evalue"), budget);
                    addText(panel, output.get("traceback"), budget, true);
                }
                case "execute_result", "display_data" -> {
                    JsonObject data = NotebookWidgetState.object(output, "data");
                    String widgetId = NotebookWidgetState.viewId(data);
                    var view = widgetId.isEmpty() ? null : widget.apply(widgetId);
                    if (view != null) { panel.add(view); break; }
                    boolean plot = group != null && (data.has("image/svg+xml") || data.has("image/png") || data.has("image/jpeg"));
                    boolean rich = group != null && data.has("text/html") && !plot;
                    if (rich) {
                        var fallback = new JPanel(new BorderLayout());
                        addText(fallback, data.has("text/plain") ? data.get("text/plain") : data.get("text/html"), budget);
                        if (fallback.getComponentCount() == 0) fallback.add(notice("Text retained in JSON."));
                        panel.add(new NotebookMarkupView(group, data.get("text/html"), fallback));
                    } else if (plot && imagesRemaining > 0) {
                        String format = data.has("image/png") ? "png" : "jpeg";
                        var source = new NotebookPreviewQueue.Plot(
                                NotebookMarkupView.join(data.get("image/svg+xml"), NotebookStaticSvg.MAX_INPUT),
                                NotebookMarkupView.join(data.get("image/" + format), NotebookOutputImage.MAX_ENCODED), format);
                        var fallback = new JPanel(new BorderLayout());
                        addText(fallback, data.get("text/plain"), budget);
                        if (fallback.getComponentCount() == 0) fallback.add(notice("Saved image retained in JSON."));
                        imagesRemaining--;
                        panel.add(new NotebookMarkupView(group, source, fallback));
                    } else {
                        if (data.has("text/plain")) addText(panel, data.get("text/plain"), budget);
                        if (plot) panel.add(notice("Image preview limit reached. Saved image retained in JSON."));
                        else if (data.has("image/png")) addWidgetImage(panel, data.get("image/png"), "png");
                        else if (data.has("image/jpeg")) addWidgetImage(panel, data.get("image/jpeg"), "jpeg");
                    }
                    if (data.keySet().stream().anyMatch(key -> !key.equals("text/plain")
                            && !(rich && key.equals("text/html")) && !(plot && key.equals("image/svg+xml")) && !key.equals("image/png") && !key.equals("image/jpeg"))) {
                        panel.add(notice("Additional MIME data is retained in JSON; markup is not executed."));
                    }
                }
                default -> panel.add(notice("Unsupported saved output is retained in JSON."));
            }
        }
        if (outputs.size() > count) panel.add(notice("Showing the first 50 outputs; all saved outputs remain in JSON."));
        if (budget.truncated) panel.add(notice("Text preview limit reached; full saved output remains in JSON."));
        return panel;
    }

    private static void addText(JPanel panel, JsonElement value, TextBudget budget) {
        addText(panel, value, budget, false);
    }

    private static void addText(JPanel panel, JsonElement value, TextBudget budget, boolean separateLines) {
        var text = new StringBuilder();
        if (value != null && value.isJsonArray()) {
            int fragments = 0;
            for (JsonElement part : value.getAsJsonArray()) {
                if (++fragments > 10_000 || budget.remaining == 0) {
                    budget.truncated = true;
                    break;
                }
                budget.append(text, part);
                if (separateLines) budget.append(text, new com.google.gson.JsonPrimitive("\n"));
            }
        } else budget.append(text, value);
        if (text.isEmpty()) return;
        var area = new JTextArea(text.toString());
        area.setRows(Math.min(12, area.getLineCount()));
        area.setColumns(80);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.getAccessibleContext().setAccessibleName("Saved notebook output");
        panel.add(area);
    }

    /** Widget updates use the separate live widget image budget and keep their literal MIME policy. */
    private void addWidgetImage(JPanel panel, JsonElement value, String format) {
        if (imagesRemaining == 0) {
            panel.add(notice("Image preview limit reached. Saved image retained in JSON."));
            return;
        }
        try {
            String encoded = NotebookMarkupView.join(value, NotebookOutputImage.MAX_ENCODED);
            if (encoded == null) throw new IllegalArgumentException("No bounded image data");
            var label = new JLabel(new ImageIcon(NotebookOutputImage.prepare(encoded, format)));
            label.getAccessibleContext().setAccessibleName("Saved notebook image");
            panel.add(label);
            imagesRemaining--;
        } catch (Exception invalid) {
            panel.add(notice("Image preview unavailable. Complete saved MIME data remains in JSON."));
        }
    }

    private static JComponent notice(String text) {
        var panel = new JPanel(new BorderLayout());
        panel.add(new JLabel(text), BorderLayout.WEST);
        return panel;
    }

    private static final class TextBudget {
        private int remaining = MAX_TEXT;
        private boolean truncated;
        private void append(StringBuilder text, JsonElement value) {
            if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return;
            String part = value.getAsString();
            int count = Math.min(part.length(), remaining);
            text.append(part, 0, count);
            remaining -= count;
            truncated |= count < part.length();
        }
    }
}
