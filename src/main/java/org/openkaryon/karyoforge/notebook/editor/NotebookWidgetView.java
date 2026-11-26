package org.openkaryon.karyoforge.notebook.editor;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

import static org.openkaryon.karyoforge.notebook.editor.NotebookWidgetState.*;

/** Swing views for standard ipywidgets, without loading widget modules or interpreting markup. */
final class NotebookWidgetView extends JPanel {
    private static final Set<String> MODULES = Set.of("@jupyter-widgets/controls", "@jupyter-widgets/base", "@jupyter-widgets/output");
    private static final int MAX_TEXT = 64_000;
    private final NotebookWidgetState models;
    private final BiConsumer<String, JsonObject> send;
    static final class ImageBudget {
        private int available = 4;
    }

    private final String id;
    private final ImageBudget imageBudget;
    private int displayedImages;
    private final List<String> ancestry;
    private final JLabel description = literal("");
    private final List<NotebookWidgetView> children = new ArrayList<>();
    private JComponent control;
    private String kind = "";
    private Object signature;
    private Timer delayedChange;
    private boolean updating;

    NotebookWidgetView(NotebookWidgetState models, BiConsumer<String, JsonObject> send, String id, ImageBudget imageBudget) {
        this(models, send, id, List.of(), new int[]{64}, imageBudget);
    }

    void refresh() { refresh(new int[]{64}); }

    private void refresh(int[] remaining) {
        if (ancestry.size() >= 16 || remaining[0]-- <= 0 || ancestry.contains(id)) {
            replace("cycle", literal("Widget layout exceeds its display limits."));
            return;
        }
        var model = models.model(id);
        if (model == null) {
            replace("missing", literal("Widget state is unavailable. Run the cell or connect to its kernel."));
            return;
        }
        var state = model.state;
        String modelName = string(state, "_model_name");
        if (!MODULES.contains(string(state, "_model_module"))) {
            replace("custom", literal("Saved custom widget: " + limited(modelName, 240)));
            return;
        }
        if (!modelName.equals(kind)) replace(modelName, create(modelName));
        updating = true;
        try {
            String label = limited(string(state, "description"), 1024);
            description.setText(label);
            description.setVisible(!label.isEmpty() && !"ButtonModel".equals(kind));
            boolean enabled = models.live(id);
            control.setEnabled(enabled);
            control.getAccessibleContext().setAccessibleName(label.isEmpty() ? kind : label);
            setToolTipText(model.live ? "Live Jupyter widget" : "Saved widget state. Connect to its kernel to interact.");
            if (!enabled && delayedChange != null) delayedChange.stop();
            switch (kind) {
                case "ButtonModel" -> ((JButton) control).setText(label.isEmpty() ? "Button" : label);
                case "CheckboxModel", "ToggleButtonModel" -> ((AbstractButton) control).setSelected(flag(state, "value"));
                case "IntSliderModel" -> updateSlider((JSlider) control, state);
                case "IntProgressModel" -> updateProgress((JProgressBar) control, state);
                case "IntTextModel", "BoundedIntTextModel", "FloatSliderModel", "FloatTextModel", "BoundedFloatTextModel" ->
                        updateNumber((JSpinner) control, state);
                case "TextModel", "TextareaModel", "LabelModel", "HTMLModel", "HTMLMathModel" -> {
                    var field = (JTextComponent) control;
                    String text = limited(string(state, "value"), MAX_TEXT);
                    if ((delayedChange == null || !delayedChange.isRunning()) && !text.equals(field.getText())) field.setText(text);
                }
                case "DropdownModel", "RadioButtonsModel", "SelectModel", "SelectionSliderModel" -> updateChoices(state);
                case "OutputModel" -> updateOutputs(state);
                case "BoxModel", "VBoxModel", "HBoxModel", "AccordionModel", "TabModel" -> updateChildren(state, remaining);
                default -> { }
            }
        } catch (IllegalArgumentException invalid) {
            control.setEnabled(false);
            setToolTipText("Invalid native widget state. Its JSON was retained.");
        } finally {
            updating = false;
        }
    }

    private void replace(String name, JComponent next) {
        if (name.equals(kind) && control != null) return;
        if (control != null) remove(control);
        releaseImages();
        if (name.equals("cycle") || name.equals("missing") || name.equals("custom")) {
            description.setVisible(false);
            if (delayedChange != null) delayedChange.stop();
        }
        for (var child : children) child.release();
        children.clear();
        kind = name;
        signature = null;
        control = next;
        add(control, BorderLayout.CENTER);
        revalidate();
        repaint();
    }

    void release() {
        releaseImages();
        if (delayedChange != null) delayedChange.stop();
        for (var child : children) child.release();
    }

    private void releaseImages() {
        imageBudget.available += displayedImages;
        displayedImages = 0;
    }

    private JComponent create(String name) {
        if (delayedChange != null) delayedChange.stop();
        delayedChange = null;
        return switch (name) {
            case "ButtonModel" -> {
                var button = new JButton();
                button.putClientProperty("html.disable", true);
                button.addActionListener(event -> {
                    if (!models.live(id)) return;
                    var click = new JsonObject();
                    click.addProperty("event", "click");
                    var data = new JsonObject();
                    data.addProperty("method", "custom");
                    data.add("content", click);
                    send.accept(id, data);
                });
                yield button;
            }
            case "CheckboxModel", "ToggleButtonModel" -> {
                AbstractButton button = name.equals("CheckboxModel") ? new JCheckBox() : new JToggleButton("Toggle");
                button.putClientProperty("html.disable", true);
                button.addActionListener(event -> change("value", new JsonPrimitive(button.isSelected())));
                yield button;
            }
            case "IntSliderModel" -> {
                var slider = new JSlider();
                slider.addChangeListener(event -> {
                    if (!slider.getValueIsAdjusting() && !updating) {
                        var state = models.model(id).state;
                        int minimum = slider.getMinimum();
                        long step = Math.max(1, integer(state, "step", 1));
                        long snapped = minimum + Math.round((slider.getValue() - (double) minimum) / step) * step;
                        change("value", new JsonPrimitive(Math.clamp(snapped, minimum, slider.getMaximum())));
                    }
                });
                yield slider;
            }
            case "IntProgressModel" -> new JProgressBar();
            case "IntTextModel", "BoundedIntTextModel", "FloatSliderModel", "FloatTextModel", "BoundedFloatTextModel" -> {
                var spinner = new JSpinner();
                spinner.addChangeListener(event -> {
                    if (spinner.getValue() instanceof Number value) change("value", new JsonPrimitive(value));
                });
                yield spinner;
            }
            case "TextModel" -> editable(new JTextField(22));
            case "TextareaModel" -> editable(new JTextArea(2, 22));
            case "LabelModel", "HTMLModel", "HTMLMathModel" -> {
                var label = new JTextArea();
                label.setEditable(false);
                label.setLineWrap(true);
                label.setOpaque(false);
                yield label;
            }
            case "DropdownModel", "RadioButtonsModel", "SelectModel", "SelectionSliderModel" -> {
                var select = new JComboBox<String>();
                var renderer = new DefaultListCellRenderer();
                renderer.putClientProperty("html.disable", true);
                select.setRenderer(renderer);
                select.addActionListener(event -> {
                    if (select.getSelectedIndex() >= 0) change("index", new JsonPrimitive(select.getSelectedIndex()));
                });
                yield select;
            }
            case "BoxModel", "VBoxModel", "HBoxModel", "AccordionModel", "TabModel", "OutputModel" -> {
                var box = new JPanel();
                box.setOpaque(false);
                box.setLayout(new BoxLayout(box, name.equals("HBoxModel") ? BoxLayout.X_AXIS : BoxLayout.Y_AXIS));
                yield box;
            }
            default -> literal("Unsupported widget: " + limited(name, 240));
        };
    }

    private JComponent editable(JTextComponent field) {
        var timer = new Timer(180, event -> {
            String text = field.getText();
            if (text.length() <= MAX_TEXT) change("value", new JsonPrimitive(text));
        });
        timer.setRepeats(false);
        delayedChange = timer;
        field.getDocument().addDocumentListener(new DocumentListener() {
            private void changed() { if (!updating && models.live(id)) timer.restart(); }
            @Override public void insertUpdate(DocumentEvent event) { changed(); }
            @Override public void removeUpdate(DocumentEvent event) { changed(); }
            @Override public void changedUpdate(DocumentEvent event) { changed(); }
        });
        return field;
    }

    private void change(String key, JsonPrimitive value) {
        if (updating || !models.live(id) || value.equals(models.model(id).state.get(key))) return;
        var state = new JsonObject();
        state.add(key, value);
        var data = new JsonObject();
        data.addProperty("method", "update");
        data.add("state", state);
        data.add("buffer_paths", new JsonArray());
        send.accept(id, data);
    }

    private void updateChildren(JsonObject state, int[] remaining) {
        var references = array(state, "children");
        if (!references.equals(signature)) {
            signature = references;
            for (var child : children) child.release();
            children.clear();
            var box = (JPanel) control;
            box.removeAll();
            var parents = new ArrayList<>(ancestry);
            parents.add(id);
            for (int index = 0; index < Math.min(100, references.size()) && remaining[0] > 0; index++) {
                var reference = references.get(index);
                if (!reference.isJsonPrimitive() || !reference.getAsJsonPrimitive().isString()) continue;
                String value = reference.getAsString();
                if (!value.startsWith(MODEL_PREFIX)) continue;
                var child = new NotebookWidgetView(models, send, value.substring(MODEL_PREFIX.length()), parents, remaining, imageBudget);
                children.add(child);
                box.add(child);
            }
            box.revalidate();
            box.repaint();
        } else {
            for (var child : children) child.refresh(remaining);
        }
    }

    private NotebookWidgetView(NotebookWidgetState models, BiConsumer<String, JsonObject> send, String id,
                               List<String> ancestry, int[] remaining, ImageBudget imageBudget) {
        super(new BorderLayout(5, 2));
        this.models = models;
        this.send = send;
        this.id = id;
        this.imageBudget = imageBudget;
        this.ancestry = ancestry;
        setOpaque(false);
        add(description, BorderLayout.WEST);
        refresh(remaining);
    }

    private void updateOutputs(JsonObject state) {
        var outputs = array(state, "outputs");
        if (outputs.equals(signature)) return;
        signature = outputs;
        var box = (JPanel) control;
        box.removeAll();
        releaseImages();
        var preview = new NotebookOutputPreview();
        preview.reserveImages(4 - imageBudget.available);
        box.add(preview.create(outputs));
        displayedImages = imageBudget.available - preview.remainingImages();
        imageBudget.available -= displayedImages;
        box.revalidate();
        box.repaint();
    }

    private void updateChoices(JsonObject state) {
        @SuppressWarnings("unchecked") var select = (JComboBox<String>) control;
        var options = array(state, "_options_labels");
        if (!options.equals(signature)) {
            signature = options;
            select.removeAllItems();
            for (int index = 0; index < Math.min(1000, options.size()); index++) {
                select.addItem(limited(text(options.get(index)), 1024));
            }
        }
        int index = integer(state, "index", -1);
        select.setSelectedIndex(index < 0 || index >= select.getItemCount() ? -1 : index);
    }

    private void updateNumber(JSpinner spinner, JsonObject state) {
        boolean integer = kind.contains("Int");
        Number value = numeric(state, "value", integer, 0);
        Number minimum = numeric(state, "min", integer, null);
        Number maximum = numeric(state, "max", integer, null);
        Number step = numeric(state, "step", integer, 1);
        if (step.doubleValue() <= 0) throw new IllegalArgumentException();
        var model = new SpinnerNumberModel(value, (Comparable<?>) minimum, (Comparable<?>) maximum, step);
        var previous = (SpinnerNumberModel) spinner.getModel();
        if (!java.util.Objects.equals(previous.getMinimum(), minimum) || !java.util.Objects.equals(previous.getMaximum(), maximum)
                || !step.equals(previous.getStepSize()) || previous.getValue().getClass() != value.getClass()) spinner.setModel(model);
        else if (!value.equals(previous.getValue())) spinner.setValue(value);
    }

    private static void updateSlider(JSlider slider, JsonObject state) {
        int min = integer(state, "min", 0), max = integer(state, "max", 100);
        if (min > max || (long) max - min > 1_000_000_000) throw new IllegalArgumentException();
        slider.getModel().setRangeProperties(Math.clamp(integer(state, "value", min), min, max), 0, min, max, slider.getValueIsAdjusting());
    }

    private static void updateProgress(JProgressBar progress, JsonObject state) {
        int min = integer(state, "min", 0), max = integer(state, "max", 100);
        if (min > max) throw new IllegalArgumentException();
        progress.getModel().setRangeProperties(Math.clamp(integer(state, "value", min), min, max), 0, min, max, false);
    }

    private static Number numeric(JsonObject state, String key, boolean integer, Integer fallback) {
        JsonElement value = state.get(key);
        if (value == null || value.isJsonNull()) {
            if (fallback == null) return null;
            if (integer) return fallback;
            return fallback.doubleValue();
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException();
        if (integer) {
            try { return value.getAsBigDecimal().intValueExact(); }
            catch (ArithmeticException invalid) { throw new IllegalArgumentException(invalid); }
        }
        double number = value.getAsDouble();
        if (!Double.isFinite(number)) throw new IllegalArgumentException();
        return number;
    }

    private static int integer(JsonObject state, String key, int fallback) { return numeric(state, key, true, fallback).intValue(); }

    private static String limited(String value, int max) { return value.length() <= max ? value : value.substring(0, max); }

    private static JLabel literal(String value) {
        var label = new JLabel();
        label.putClientProperty("html.disable", true);
        label.setText(value);
        return label;
    }
}
