package org.openkaryon.karyoforge.notebook.editor;

import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.intellij.util.ui.UIUtil;
import org.openkaryon.karyoforge.notebook.model.CellType;
import org.openkaryon.karyoforge.notebook.model.NotebookDocument;
import org.openkaryon.karyoforge.notebook.runtime.NotebookRuntimePreferences;

import javax.swing.*;
import java.util.function.BooleanSupplier;

public final class NotebookWidgetIntegrationTest extends BasePlatformTestCase {
    @Override protected TempDirTestFixture createTempDirTestFixture() { return new TempDirTestFixtureImpl(); }

    public void testControlsUpdateTheLiveKernelAndRoundTripAsPassiveState() throws Exception {
        var file = fixture("live-widgets.ipynb", """
                import ipywidgets as w
                from IPython.display import display
                count = 0
                slider = w.IntSlider(value=2, description='Amount')
                select = w.Dropdown(options=['A', '<html>B'], description='Choice')
                value = w.Text(value='first', description='Value')
                button = w.Button(description='<html>Count click')
                output = w.Output()
                image = w.Image(value=b'fixture')
                def clicked(button):
                    global count
                    count += 1
                    with output:
                        print('clicked', count)
                button.on_click(clicked)
                controls = w.VBox([slider, select, value, button, output, image])
                """, "display(controls)", "print(slider.value, select.index, value.value, count)");
        var editor = new NotebookEditor(getProject(), file);
        try {
            run(editor, 1).doClick();
            await(() -> run(editor, 2).isEnabled() && model(file).cellAt(0).executionCount() != null);
            run(editor, 2).doClick();
            await(() -> find(editor, JButton.class, "<html>Count click") != null && run(editor, 2).isEnabled());
            var button = find(editor, JButton.class, "<html>Count click");
            assertEquals("<html>Count click", button.getText());
            assertNull(button.getClientProperty(javax.swing.plaf.basic.BasicHTML.propertyKey));
            var slider = find(editor, JSlider.class, "Amount");
            assertTrue(slider.isEnabled());
            assertEquals(2, slider.getValue());
            slider.setValue(6);
            var select = find(editor, JComboBox.class, "Choice");
            select.setSelectedIndex(1);
            find(editor, JTextField.class, "Value").setText("second");
            await(() -> state(file).contains("second"));
            button.doClick();
            await(() -> state(file).contains("clicked 1"));
            assertTrue("A binary model buffer uses the standard metadata envelope",
                    state(file).contains("Zml4dHVyZQ=="));
            run(editor, 3).doClick();
            await(() -> model(file).cellAt(2).outputs().toString().contains("6 1 second 1"));
            FileDocumentManager.getInstance().saveDocument(FileDocumentManager.getInstance().getDocument(file));
        } finally { close(editor); }
        var reopened = new NotebookEditor(getProject(), file);
        try {
            var slider = find(reopened, JSlider.class, "Amount");
            assertNotNull(slider);
            assertEquals(6, slider.getValue());
            assertFalse(slider.isEnabled());
            assertFalse(find(reopened, JButton.class, "<html>Count click").isEnabled());
            assertFalse(reopened.hasOwnedKernelProcesses());
            assertTrue(UIUtil.findComponentsOfType(reopened.getComponent(), JTextArea.class).stream()
                    .anyMatch(field -> field.getText().contains("clicked 1")));
        } finally { close(reopened); }
    }

    public void testStopClearsQueuedCellsBehindACallbackAndKeepsTheKernel() throws Exception {
        var file = fixture("stop-widget.ipynb", """
                import ipywidgets as w
                from IPython.display import display
                import time
                output = w.Output()
                button = w.Button(description='Slow callback')
                def clicked(button):
                    with output:
                        print('callback started', flush=True)
                        deadline = time.monotonic() + 15
                        while time.monotonic() < deadline:
                            time.sleep(0.02)
                        print('callback completed', flush=True)
                button.on_click(clicked)
                display(w.VBox([button, output]))
                """, "print('second cell ran')");
        var editor = new NotebookEditor(getProject(), file);
        try {
            run(editor, 1).doClick();
            await(() -> find(editor, JButton.class, "Slow callback") != null && run(editor, 1).isEnabled());
            find(editor, JButton.class, "Slow callback").doClick();
            await(() -> UIUtil.findComponentsOfType(editor.getComponent(), JTextArea.class).stream()
                    .anyMatch(field -> field.getText().contains("callback started")));
            run(editor, 2).doClick();
            find(editor, JButton.class, "Stop").doClick();
            await(() -> run(editor, 2).isEnabled() && !find(editor, JButton.class, "Stop").isEnabled());
            assertTrue(model(file).cellAt(1).outputs().isEmpty());
            assertFalse(state(file).contains("callback completed"));
            assertTrue(find(editor, JButton.class, "Slow callback").isEnabled());
            run(editor, 2).doClick();
            await(() -> model(file).cellAt(1).outputs().toString().contains("second cell ran"));
        } finally { close(editor); }
    }

    private VirtualFile fixture(String name, String... cells) throws Exception {
        var notebook = NotebookDocument.create();
        for (int index = 0; index < cells.length; index++) notebook.insertCell(index, CellType.CODE, cells[index]);
        var file = myFixture.addFileToProject(name, notebook.toJson()).getVirtualFile();
        String path = System.getProperty("karyoforge.notebook.python", "");
        assertFalse("Supply a notebook runtime with ipywidgets", path.isBlank());
        getProject().getService(NotebookRuntimePreferences.class).select(file.getUrl(), path);
        return file;
    }

    private static NotebookDocument model(VirtualFile file) {
        try { return NotebookDocument.parse(FileDocumentManager.getInstance().getDocument(file).getText()); }
        catch (org.openkaryon.karyoforge.notebook.model.NotebookFormatException failure) { throw new AssertionError(failure); }
    }

    private static String state(VirtualFile file) { return model(file).metadata().toString(); }

    private static void await(BooleanSupplier condition) {
        PlatformTestUtil.waitWithEventsDispatching("Expected a live widget and its notebook update", condition, 60);
    }

    private static void close(NotebookEditor editor) {
        Disposer.dispose(editor);
        await(() -> !editor.hasOwnedKernelProcesses());
    }

    private static JButton run(NotebookEditor editor, int position) { return find(editor, JButton.class, "Run cell " + position); }

    private static <T extends JComponent> T find(NotebookEditor editor, Class<T> type, String name) {
        return UIUtil.findComponentsOfType(editor.getComponent(), type).stream()
                .filter(control -> name.equals(control.getAccessibleContext().getAccessibleName()))
                .findFirst().orElse(null);
    }
}
