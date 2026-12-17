package org.openkaryon.karyoforge.notebook.editor;

import com.google.gson.JsonParser;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.openkaryon.karyoforge.notebook.model.CellType;
import org.openkaryon.karyoforge.notebook.model.NotebookDocument;

import javax.swing.*;

public final class NotebookCellEditingIntegrationTest extends BasePlatformTestCase {
    private static final String ORIGINAL = """
            {"nbformat":4,"nbformat_minor":0,"metadata":{"custom":{"number":1.2300e+02}},"cells":[
              {"cell_type":"code","metadata":{"tags":["retained"]},"source":["value = 1\\n","print(value)"],
               "execution_count":7,"outputs":[{"output_type":"display_data","metadata":{},
               "data":{"text/plain":"old result","application/vnd.custom+json":{"kept":true}}}]}]}
            """;

    public void testCellTypingSavesThroughTheBackingDocumentAndNativeUndoRedo() throws Exception {
        VirtualFile file = fixture("editing.ipynb", ORIGINAL);
        Document backing = FileDocumentManager.getInstance().getDocument(file);
        var editor = new NotebookEditor(getProject(), file);
        try {
            Editor source = sourceEditor(backing, "value = 1\nprint(value)");
            assertFalse(source.isViewer());
            WriteCommandAction.runWriteCommandAction(getProject(), "First cell change", "notebook-first-change",
                    () -> source.getDocument().setText("value = 42\nprint(value)"));
            String stableId = model(backing).cellAt(0).id();
            WriteCommandAction.runWriteCommandAction(getProject(), "Second cell change", "notebook-second-change",
                    () -> source.getDocument().setText("value = 43\nprint(value)"));
            assertEquals("value = 43\nprint(value)", model(backing).cell(stableId).source());
            assertEquals(5, model(backing).formatMinor());
            assertEquals(1, model(backing).cell(stableId).outputs().size());
            assertEquals("1.2300e+02", model(backing).metadata().getAsJsonObject("custom").get("number").getAsString());
            assertTrue(editor.isModified());
            FileDocumentManager.getInstance().saveDocument(backing);
            assertFalse(editor.isModified());
            assertEquals("value = 43\nprint(value)", NotebookDocument.parse(new String(file.contentsToByteArray(), file.getCharset())).cell(stableId).source());
            var undo = UndoManager.getInstance(getProject());
            assertTrue(undo.isUndoAvailable(editor));
            undo.undo(editor);
            events();
            assertEquals("value = 42\nprint(value)", model(backing).cell(stableId).source());
            undo.undo(editor);
            events();
            assertEquals(ORIGINAL, backing.getText());
            undo.redo(editor);
            events();
            assertEquals("value = 42\nprint(value)", model(backing).cell(stableId).source());
            assertEquals("value = 42\nprint(value)", sourceEditor(backing, "value = 42\nprint(value)").getDocument().getText());
        } finally { Disposer.dispose(editor); }
    }

    public void testStructuralActionsPreservePayloadAndRejectedConversionIsAtomic() throws Exception {
        VirtualFile file = fixture("operations.ipynb", ORIGINAL);
        Document backing = FileDocumentManager.getInstance().getDocument(file);
        var editor = new NotebookEditor(getProject(), file);
        try {
            type(editor, "Cell 1 type").setSelectedItem("Markdown");
            events();
            assertEquals(ORIGINAL, backing.getText());
            assertTrue(NotebookEditorIntegrationTest.components(editor.getComponent(), JLabel.class).stream()
                    .anyMatch(label -> label.getText() != null && label.getText().contains("Clear this cell")));
            button(editor, "Clear cell 1 outputs").doClick();
            assertTrue(model(backing).cellAt(0).outputs().isEmpty());
            UndoManager.getInstance(getProject()).undo(editor);
            events();
            assertEquals(ORIGINAL, backing.getText());
            button(editor, "Clear cell 1 outputs").doClick();
            type(editor, "Cell 1 type").setSelectedItem("Markdown");
            assertEquals(CellType.MARKDOWN, model(backing).cellAt(0).type());
            assertEquals("retained", model(backing).cellAt(0).metadata().getAsJsonArray("tags").get(0).getAsString());
            NotebookEditorIntegrationTest.components(editor.getComponent(), JButton.class).stream()
                    .filter(button -> button.getText().equals("Add Raw")).findFirst().orElseThrow().doClick();
            assertEquals(2, model(backing).cells().size());
            button(editor, "Move cell 2 up").doClick();
            assertEquals(CellType.RAW, model(backing).cellAt(0).type());
            button(editor, "Delete cell 1").doClick();
            assertEquals(1, model(backing).cells().size());
            assertEquals(CellType.MARKDOWN, model(backing).cellAt(0).type());
            UndoManager.getInstance(getProject()).undo(editor);
            events();
            assertEquals(2, model(backing).cells().size());
            assertEquals(CellType.RAW, model(backing).cellAt(0).type());
        } finally { Disposer.dispose(editor); }
    }

    public void testReadOnlyFilesAndMetadataLocksKeepTheirSourceAndFields() throws Exception {
        var json = JsonParser.parseString(ORIGINAL).getAsJsonObject();
        json.getAsJsonArray("cells").get(0).getAsJsonObject().getAsJsonObject("metadata").addProperty("editable", false);
        VirtualFile file = fixture("locked.ipynb", json.toString());
        Document backing = FileDocumentManager.getInstance().getDocument(file);
        String original = backing.getText();
        var editor = new NotebookEditor(getProject(), file);
        try {
            assertTrue(sourceEditor(backing, "value = 1\nprint(value)").isViewer());
            assertFalse(type(editor, "Cell 1 type").isEnabled());
            assertFalse(button(editor, "Delete cell 1").isEnabled());
            button(editor, "Delete cell 1").doClick();
            assertEquals(original, backing.getText());
        } finally { Disposer.dispose(editor); }
        backing.setReadOnly(true);
        editor = new NotebookEditor(getProject(), file);
        try {
            assertTrue(NotebookEditorIntegrationTest.components(editor.getComponent(), JButton.class).stream()
                    .filter(button -> button.getText().startsWith("Add ")).noneMatch(JButton::isEnabled));
            assertTrue(sourceEditor(backing, "value = 1\nprint(value)").isViewer());
            assertEquals(original, backing.getText());
        } finally { Disposer.dispose(editor); backing.setReadOnly(false); }
    }

    public void testAnExternalJsonChangeCannotBeOverwrittenByAStaleCellProjection() throws Exception {
        VirtualFile file = fixture("external.ipynb", ORIGINAL);
        Document backing = FileDocumentManager.getInstance().getDocument(file);
        var editor = new NotebookEditor(getProject(), file);
        try {
            Editor stale = sourceEditor(backing, "value = 1\nprint(value)");
            String external = ORIGINAL.replace("value = 1", "value = 99");
            WriteCommandAction.runWriteCommandAction(getProject(), "External JSON edit", "notebook-external-change", () -> {
                backing.setText(external);
                stale.getDocument().setText("stale source must not win");
            });
            events();
            assertEquals(external, backing.getText());
            assertEquals("value = 99\nprint(value)", model(backing).cellAt(0).source());
            assertEquals("value = 99\nprint(value)", sourceEditor(backing, "value = 99\nprint(value)").getDocument().getText());
        } finally { Disposer.dispose(editor); }
    }

    public void testClearingRichOutputAndUndoPreserveTheOriginalMimeBundle() throws Exception {
        String source = ORIGINAL.replace("\"old result\"", "\"old result\",\"text/html\":\"<b>result</b>\"");
        var file = fixture("preview.ipynb", source);
        var backing = FileDocumentManager.getInstance().getDocument(file);
        var editor = new NotebookEditor(getProject(), file);
        try {
            button(editor, "Clear cell 1 outputs").doClick(0);
            events();
            assertEquals(0, model(backing).cellAt(0).outputs().size());
            assertEmpty(NotebookEditorIntegrationTest.components(editor.getComponent(), NotebookMarkupView.class));
            UndoManager.getInstance(getProject()).undo(editor);
            PlatformTestUtil.waitWithEventsDispatching("Restored preview", () ->
                    NotebookEditorIntegrationTest.components(editor.getComponent(), NotebookMarkupView.class)
                            .stream().anyMatch(view -> !NotebookEditorIntegrationTest.components(view, JEditorPane.class).isEmpty()), 10);
            assertEquals(source, backing.getText());
        } finally { Disposer.dispose(editor); }
    }

    public void testSelectionCaretAndMovedCellFollowThePageWithoutEditingOnReturn() throws Exception {
        var model = NotebookDocument.create();
        for (int i = 0; i < 21; i++) model.insertCell(i, CellType.CODE, "value = " + i);
        var file = fixture("focus.ipynb", model.toJson());
        var backing = FileDocumentManager.getInstance().getDocument(file);
        var editor = new NotebookEditor(getProject(), file);
        try {
            button(editor, "Move cell 20 down").doClick(0);
            events();
            var source = sourceEditor(backing, "value = 19");
            assertSame(source.getContentComponent(), editor.getPreferredFocusedComponent());
            source.getCaretModel().moveToOffset(6);
            editor.deselectNotify();
            String updated = backing.getText().replace("value = 19", "value = 191");
            WriteCommandAction.runWriteCommandAction(getProject(), () -> backing.setText(updated));
            editor.selectNotify();
            events();
            assertTrue(source.isDisposed());
            var replacement = sourceEditor(backing, "value = 191");
            assertSame(replacement.getContentComponent(), editor.getPreferredFocusedComponent());
            assertEquals(6, replacement.getCaretModel().getOffset());
            assertEquals(updated, backing.getText());
            assertFalse(editor.hasOwnedKernelProcesses());
        } finally { Disposer.dispose(editor); }
    }

    public void testShortcutIsLocalAndRetiredWithTheSourceEditor() throws Exception {
        var model = NotebookDocument.create();
        model.addCell(CellType.CODE);
        model.insertCell(1, CellType.MARKDOWN, "# Markdown");
        var file = fixture("action.ipynb", model.toJson());
        var backing = FileDocumentManager.getInstance().getDocument(file);
        var editor = new NotebookEditor(getProject(), file);
        try {
            var code = editor.getPreferredFocusedComponent();
            var action = com.intellij.openapi.actionSystem.ex.ActionUtil.getActions(code).stream()
                    .filter(NotebookRunCellAction.class::isInstance).findFirst().orElseThrow();
            var note = sourceEditor(backing, "# Markdown").getContentComponent();
            assertFalse(com.intellij.openapi.actionSystem.ex.ActionUtil.getActions(note).stream()
                    .anyMatch(NotebookRunCellAction.class::isInstance));
            var event = com.intellij.openapi.actionSystem.AnActionEvent.createEvent(action,
                    com.intellij.openapi.actionSystem.DataContext.EMPTY_CONTEXT, new com.intellij.openapi.actionSystem.Presentation(),
                    "Notebook", com.intellij.openapi.actionSystem.ActionUiKind.NONE, null);
            action.update(event);
            assertTrue(event.getPresentation().isEnabled());
            editor.deselectNotify();
            action.update(event);
            assertFalse(event.getPresentation().isEnabled());
            editor.selectNotify();
            button(editor, "Move cell 1 down").doClick(0);
            action.update(event);
            assertFalse(event.getPresentation().isEnabled());
            assertFalse(com.intellij.openapi.actionSystem.ex.ActionUtil.getActions(code).contains(action));
            assertFalse(editor.hasOwnedKernelProcesses());
        } finally { Disposer.dispose(editor); }
    }

    public void testSharedDocumentReloadKeepsScrollAndCancelsStalePageRestore() {
        var model = NotebookDocument.create();
        for (int i = 0; i < 21; i++) model.insertCell(i, CellType.CODE, "value = " + i);
        var file = fixture("scroll.ipynb", model.toJson());
        var backing = FileDocumentManager.getInstance().getDocument(file);
        var editor = new NotebookEditor(getProject(), file);
        try {
            var page = NotebookEditorIntegrationTest.components(editor.getComponent(), JScrollPane.class).stream()
                    .filter(item -> "Notebook page".equals(item.getAccessibleContext().getAccessibleName()))
                    .findFirst().orElseThrow();
            page.setSize(740, 410);
            page.doLayout();
            var view = page.getViewport();
            view.doLayout();
            view.setViewPosition(new java.awt.Point(0, 360));
            assertEquals(360, view.getViewPosition().y);
            editor.deselectNotify();
            WriteCommandAction.runWriteCommandAction(getProject(), () ->
                    backing.setText(backing.getText().replace("value = 5", "value = 500")));
            editor.selectNotify();
            events();
            assertEquals(360, view.getViewPosition().y);
            var next = NotebookEditorIntegrationTest.components(editor.getComponent(), JButton.class).stream()
                    .filter(b -> "Next cells".equals(b.getText())).findFirst().orElseThrow();
            next.doClick(0);
            events();
            assertEquals(0, view.getViewPosition().y);
        } finally { Disposer.dispose(editor); }
    }

    public void testCompactActionsExpandWithoutChangingTheNotebook() throws Exception {
        var file = fixture("compact.ipynb", ORIGINAL);
        var editor = new NotebookEditor(getProject(), file);
        try {
            var kernel = NotebookEditorIntegrationTest.components(editor.getComponent(), JPanel.class).stream()
                    .filter(panel -> "Notebook kernel options".equals(panel.getAccessibleContext().getAccessibleName()))
                    .findFirst().orElseThrow();
            var settings = button(editor, "Notebook kernel settings");
            assertFalse(kernel.isVisible());
            assertFalse(button(editor, "Next cells").isVisible());
            assertFalse(button(editor, "Previous cells").isVisible());
            assertTrue(button(editor, "Run cell 1").isVisible());
            assertFalse(button(editor, "Delete cell 1").isVisible());
            var bar = (JPanel) kernel.getParent();
            for (int width : new int[]{460, 1100, 1386}) {
                org.openkaryon.karyoforge.NativePanelEvidence.capture(bar, "notebook", width);
            }
            settings.doClick(0);
            assertTrue(kernel.isVisible());
            org.openkaryon.karyoforge.NativePanelEvidence.capture(bar, "kernel", 1100);
            org.openkaryon.karyoforge.NativePanelEvidence.capture(bar, "kernel", 460);
            button(editor, "Cell 1 options").doClick(0);
            assertTrue(button(editor, "Delete cell 1").isVisible());
            assertTrue(button(editor, "Clear cell 1 outputs").isVisible());
            assertFalse(button(editor, "Move cell 1 up").isEnabled());
            button(editor, "Cell 1 options").doClick(0);
            assertFalse(button(editor, "Clear cell 1 outputs").isVisible());
            settings.doClick(0);
            assertFalse(kernel.isVisible());
            assertEquals(ORIGINAL, FileDocumentManager.getInstance().getDocument(file).getText());
            assertFalse(editor.isModified());
        } finally { Disposer.dispose(editor); }
    }

    public void testToolbarWrapsAtNarrowWidthsAndWithLargerControls() {
        var editor = new NotebookEditor(getProject(), fixture("layout.ipynb", ORIGINAL));
        try {
            var toolbar = NotebookEditorIntegrationTest.components(editor.getComponent(), JPanel.class).stream()
                    .filter(panel -> "Notebook actions".equals(panel.getAccessibleContext().getAccessibleName()))
                    .findFirst().orElseThrow();
            for (float scale : new float[]{1f, 1.5f}) {
                for (var item : toolbar.getComponents()) item.setFont(item.getFont().deriveFont(13f * scale));
                toolbar.setSize(1386, 1000);
                toolbar.doLayout();
                int centre = toolbar.getComponent(0).getY() + toolbar.getComponent(0).getHeight() / 2;
                for (var item : toolbar.getComponents()) if (item.isVisible()) {
                    assertTrue(item.getY() <= centre && centre < item.getY() + item.getHeight());
                }
                toolbar.setSize(460, 1000);
                toolbar.doLayout();
                int height = toolbar.getPreferredSize().height;
                for (var item : toolbar.getComponents()) {
                    assertTrue(item.getX() >= 0 && item.getX() + item.getWidth() <= toolbar.getWidth());
                    assertTrue(item.getY() + item.getHeight() <= height);
                }
            }
        } finally { Disposer.dispose(editor); }
    }

    private VirtualFile fixture(String name, String text) {
        var file = myFixture.addFileToProject(name, text).getVirtualFile();
        FileDocumentManager.getInstance().saveDocument(FileDocumentManager.getInstance().getDocument(file));
        return file;
    }
    private Editor sourceEditor(Document backing, String source) {
        return java.util.Arrays.stream(EditorFactory.getInstance().getAllEditors())
                .filter(editor -> editor.getProject() == getProject() && editor.getDocument() != backing
                        && editor.getDocument().getText().equals(source)).findFirst().orElseThrow();
    }
    private static NotebookDocument model(Document document) throws Exception { return NotebookDocument.parse(document.getText()); }
    private static void events() { PlatformTestUtil.dispatchAllEventsInIdeEventQueue(); }
    private static JButton button(NotebookEditor editor, String accessibleName) {
        return NotebookEditorIntegrationTest.components(editor.getComponent(), JButton.class).stream()
                .filter(button -> accessibleName.equals(button.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow();
    }
    private static JComboBox<?> type(NotebookEditor editor, String accessibleName) {
        return NotebookEditorIntegrationTest.components(editor.getComponent(), JComboBox.class).stream()
                .filter(combo -> accessibleName.equals(combo.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow();
    }
}
