package org.openkaryon.karyoforge.notebook.editor;

import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.wm.IdeFocusManager;

import javax.swing.*;
import java.awt.Point;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.util.Map;

/** Cell selection belongs to this editor instance, including when a split view hides its source. */
final class NotebookCellFocus {
    private final Map<String, Editor> editors;
    private final JScrollPane scroll;
    private String selected;
    private int caret;
    private Point viewport;
    private long revision;

    NotebookCellFocus(Map<String, Editor> editors, JScrollPane scroll) {
        this.editors = editors;
        this.scroll = scroll;
    }

    void track(String id, Editor editor) {
        editor.getContentComponent().addFocusListener(new FocusAdapter() {
            @Override public void focusGained(FocusEvent event) {
                if (editors.get(id) == editor) {
                    selected = id;
                    revision++;
                }
            }
        });
    }

    void capture() {
        revision++;
        var editor = editors.get(selected);
        if (editor == null || editor.isDisposed()) return;
        caret = editor.getCaretModel().getOffset();
        viewport = scroll.getViewport().getViewPosition();
    }

    void restore() {
        Editor editor = editors.get(selected);
        if (editor == null) {
            selected = editors.isEmpty() ? null : editors.keySet().iterator().next();
            viewport = null;
            caret = 0;
            scroll.getViewport().setViewPosition(new Point());
            return;
        }
        editor.getCaretModel().moveToOffset(Math.min(caret, editor.getDocument().getTextLength()));
        if (viewport == null) return;
        long expected = ++revision;
        Point position = viewport;
        SwingUtilities.invokeLater(() -> {
            if (expected != revision || editor.isDisposed() || editors.get(selected) != editor) return;
            var view = scroll.getViewport();
            var size = view.getViewSize();
            var extent = view.getExtentSize();
            view.setViewPosition(new Point(Math.max(0, Math.min(position.x, size.width - extent.width)),
                    Math.max(0, Math.min(position.y, size.height - extent.height))));
        });
    }

    void select(String id) {
        var editor = editors.get(id);
        if (editor == null) return;
        selected = id;
        long expected = ++revision;
        SwingUtilities.invokeLater(() -> {
            if (expected != revision || editor.isDisposed() || editors.get(id) != editor) return;
            JComponent target = editor.getContentComponent();
            if (!target.isShowing()) return;
            var source = editor.getComponent();
            var rect = new java.awt.Rectangle(0, 0, source.getWidth(),
                    Math.min(source.getHeight(), scroll.getViewport().getExtentSize().height));
            source.scrollRectToVisible(rect);
            IdeFocusManager.getInstance(editor.getProject()).requestFocus(target, false);
        });
    }

    JComponent preferred(JComponent fallback) {
        var editor = editors.get(selected);
        if (editor == null && !editors.isEmpty()) editor = editors.values().iterator().next();
        return editor == null ? fallback : editor.getContentComponent();
    }
}
