package org.openkaryon.karyoforge.notebook.editor;

import com.google.gson.JsonElement;

import javax.swing.*;
import javax.swing.text.DefaultCaret;
import javax.swing.text.html.HTMLEditorKit;
import java.awt.BorderLayout;
import java.awt.CardLayout;

/** Raw markup never reaches the Swing HTML reader. The text alternative is always literal. */
final class NotebookMarkupView extends JPanel {
    private final CardLayout layout = new CardLayout();
    private final JPanel body = new JPanel(layout);
    private final JLabel status = new JLabel("Preparing HTML preview…");
    private final JToggleButton text = new JToggleButton("Text");

    NotebookMarkupView(NotebookPreviewQueue.Group group, JsonElement html, JComponent fallback) {
        this(group, fallback);
        var source = join(html, NotebookStaticHtml.MAX_INPUT);
        if (source == null || !group.enqueue(source, this::publish)) publish(null);
    }

    NotebookMarkupView(NotebookPreviewQueue.Group group, NotebookPreviewQueue.Plot plot, JComponent fallback) {
        this(group, fallback);
        status.setText("Preparing image preview…");
        if (!group.enqueue(plot, this::publish)) publish(null);
    }

    private NotebookMarkupView(NotebookPreviewQueue.Group group, JComponent fallback) {
        super(new BorderLayout());
        var header = new JPanel(new BorderLayout());
        header.add(status, BorderLayout.CENTER);
        header.add(text, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);
        body.add(fallback, "text");
        add(body);
        text.getAccessibleContext().setAccessibleName("Show literal notebook output");
        text.addActionListener(event -> {
            layout.show(body, text.isSelected() ? "text" : "preview");
            group.resize();
        });
    }

    private void publish(NotebookPreviewQueue.Preview preview) {
        if (preview != null) {
            try {
                if (preview.image() != null) {
                    var picture = new JLabel(new ImageIcon(preview.image()));
                    picture.getAccessibleContext().setAccessibleName("Saved notebook image");
                    body.add(picture, "preview");
                    status.setText("Static " + preview.format() + (preview.reduced() ? " · simplified" : ""));
                    if (!text.isSelected()) layout.show(body, "preview");
                    return;
                }
                var pane = new JEditorPane();
                pane.setEditable(false);
                pane.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
                pane.setEditorKit(new HTMLEditorKit());
                pane.setFont(UIManager.getFont("Label.font"));
                if (pane.getCaret() instanceof DefaultCaret caret) caret.setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
                pane.getAccessibleContext().setAccessibleName("Static notebook HTML");
                pane.setText("<html><body>" + preview.body() + "</body></html>");
                body.add(pane, "preview");
                status.setText(preview.reduced() ? "Static HTML · simplified" : "Static HTML");
                if (!text.isSelected()) layout.show(body, "preview");
                return;
            } catch (RuntimeException invalid) {
                // A failed preview must leave its text available.
            }
        }
        status.setText("Static preview unavailable. Original output retained.");
        text.setSelected(true);
        text.setEnabled(false);
        layout.show(body, "text");
    }

    static String join(JsonElement value, int limit) {
        if (value == null) return null;
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            var text = value.getAsString();
            return text.length() <= limit ? text : null;
        }
        if (!value.isJsonArray() || value.getAsJsonArray().size() > 10_000) return null;
        var text = new StringBuilder();
        for (var part : value.getAsJsonArray()) {
            if (!part.isJsonPrimitive() || !part.getAsJsonPrimitive().isString()) return null;
            String line = part.getAsString();
            if (line.length() > limit - text.length()) return null;
            text.append(line);
        }
        return text.toString();
    }
}
