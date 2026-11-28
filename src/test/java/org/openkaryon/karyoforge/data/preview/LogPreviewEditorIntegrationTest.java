package org.openkaryon.karyoforge.data.preview;

import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.FileEditorProvider;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.FileEditorManagerTestCase;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JTable;
import javax.swing.JTextArea;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.stream.Stream;

public final class LogPreviewEditorIntegrationTest extends FileEditorManagerTestCase {
    private static LightProjectDescriptor descriptor;

    @Override protected LightProjectDescriptor getProjectDescriptor() {
        if (descriptor == null) {
            var original = super.getProjectDescriptor();
            descriptor = new LightProjectDescriptor() {
                @Override public OpenProjectTask getOpenProjectOptions() { return original.getOpenProjectOptions(); }
            };
        }
        return descriptor;
    }

    @Override protected TempDirTestFixture createTempDirTestFixture() { return new TempDirTestFixtureImpl(); }

    public void testRegisteredLogsKeepNativeTextAndDoNotClaimOtherFormats() throws Exception {
        var provider = FileEditorProvider.EP_FILE_EDITOR_PROVIDER.getExtensionList().stream()
                .filter(LogPreviewProvider.class::isInstance).findFirst().orElseThrow();
        for (String name : new String[]{"native.log", "native.OUT", "native.err"}) {
            var file = myFixture.getTempDirFixture().createFile(name, "first\nsecond\n");
            var manager = FileEditorManager.getInstance(getProject());
            try {
                var editors = manager.openFile(file, true);
                assertTrue(Arrays.stream(editors).anyMatch(TextEditor.class::isInstance));
                var preview = Arrays.stream(editors).filter(PreviewEditor.class::isInstance).map(PreviewEditor.class::cast).findFirst().orElseThrow();
                manager.setSelectedEditor(file, LogPreviewProvider.ID);
                var grid = (JTable) preview.getPreferredFocusedComponent();
                PlatformTestUtil.waitWithEventsDispatching("Registered log preview loads", () -> grid.getRowCount() == 2, 20);
                assertEquals("second", grid.getValueAt(1, 1));
                assertTrue(button(preview, "Tail 64 KiB").isVisible());
                assertFalse(grid.isCellEditable(0, 1));
                assertEquals("first\nsecond\n", Files.readString(file.toNioPath()));
            } finally { manager.closeFile(file); }
        }
        for (String name : new String[]{"native.csv", "native.vcf", "native.log.gz", "native.txt"}) {
            assertFalse(provider.accept(getProject(), myFixture.getTempDirFixture().createFile(name, "")));
        }
        var csv = myFixture.getTempDirFixture().createFile("table.csv", "id,value\n1,x\n");
        var preview = (PreviewEditor) new DelimitedPreviewProvider().createEditor(getProject(), csv);
        try { assertFalse(button(preview, "Tail 64 KiB").isVisible()); }
        finally { Disposer.dispose(preview); }
    }

    public void testTailCreatesAnExplicitSnapshotAndReloadRestoresTheBeginning() throws Exception {
        String source = "prefix\n".repeat(12000) + "owned final line\n";
        var file = myFixture.getTempDirFixture().createFile("snapshots.log", source);
        var preview = (PreviewEditor) new LogPreviewProvider().createEditor(getProject(), file);
        try {
            preview.selectNotify();
            var grid = (JTable) preview.getPreferredFocusedComponent();
            PlatformTestUtil.waitWithEventsDispatching("Beginning loads", () -> grid.getRowCount() == 200, 20);
            button(preview, "Next page").doClick(0);
            PlatformTestUtil.waitWithEventsDispatching("Second page loads", () -> "201".equals(grid.getValueAt(0, 0)), 20);
            assertTrue(button(preview, "Previous page").isEnabled());
            button(preview, "Tail 64 KiB").doClick(0);
            PlatformTestUtil.waitWithEventsDispatching("Tail snapshot loads", () -> !button(preview, "Previous page").isEnabled() && area(preview, "Preview metadata").getText().contains("Tail window"), 20);
            assertEquals("1", grid.getValueAt(0, 0));
            assertTrue(area(preview, "Preview metadata").getText().contains("line numbers are relative"));
            assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(preview));
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
            button(preview, "Reload preview").doClick(0);
            PlatformTestUtil.waitWithEventsDispatching("Reload returns to the beginning", () -> !area(preview, "Preview metadata").getText().contains("Tail window"), 20);
            assertEquals("1", grid.getValueAt(0, 0));
            assertEquals("Record 1 · Byte 0\nLine / record: 1\nText: prefix", area(preview, "Preview record details").getText());
            assertEquals(source, Files.readString(file.toNioPath()));
        } finally { Disposer.dispose(preview); }
    }

    public void testUnsavedTextBlocksTailAndNewTailAcceptsTheSavedVersion() throws Exception {
        var file = myFixture.getTempDirFixture().createFile("changed.log", "old\n");
        var preview = (PreviewEditor) new LogPreviewProvider().createEditor(getProject(), file);
        try {
            preview.selectNotify();
            var grid = (JTable) preview.getPreferredFocusedComponent();
            PlatformTestUtil.waitWithEventsDispatching("Original saved log appears", () -> grid.getRowCount() == 1, 20);
            var documents = FileDocumentManager.getInstance();
            var document = documents.getDocument(file);
            assertNotNull(document);
            WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText("saved new\n"));
            button(preview, "Tail 64 KiB").doClick(0);
            assertTrue(status(preview).contains("Save the Text editor"));
            assertEquals("old", grid.getValueAt(0, 1));
            assertEquals("old\n", Files.readString(file.toNioPath()));
            documents.saveDocument(document);
            button(preview, "Tail 64 KiB").doClick(0);
            PlatformTestUtil.waitWithEventsDispatching("Explicit Tail accepts the new saved snapshot", () -> "saved new".equals(grid.getValueAt(0, 1)), 20);
            assertEquals("saved new\n", Files.readString(file.toNioPath()));
        } finally { Disposer.dispose(preview); }
    }

    public void testStoppedTailAndDisposedReadsCannotPublish() throws Exception {
        String key = "intellij.progress.task.ignoreHeadless";
        String previous = System.getProperty(key);
        System.setProperty(key, "true");
        try {
            var file = myFixture.getTempDirFixture().createFile("stop.log", "line\n".repeat(15000));
            var preview = (PreviewEditor) new LogPreviewProvider().createEditor(getProject(), file);
            try {
                preview.selectNotify();
                var grid = (JTable) preview.getPreferredFocusedComponent();
                PlatformTestUtil.waitWithEventsDispatching("First page arrives", () -> grid.getRowCount() == 200, 20);
                button(preview, "Tail 64 KiB").doClick(0);
                assertFalse(button(preview, "Tail 64 KiB").isEnabled());
                button(preview, "Stop reading").doClick(0);
                assertEquals("Reading stopped.", status(preview));
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
                assertEquals("Reading stopped.", status(preview));
                assertTrue(area(preview, "Preview metadata").getText().isEmpty());
                button(preview, "Tail 64 KiB").doClick(0);
                Disposer.dispose(preview);
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
                assertFalse(preview.isValid());
                assertEquals(200, grid.getRowCount());
            } finally { if (preview.isValid()) Disposer.dispose(preview); }
        } finally {
            if (previous == null) System.clearProperty(key); else System.setProperty(key, previous);
        }
    }

    private static JButton button(PreviewEditor editor, String name) {
        return find(editor.getComponent(), JButton.class).filter(b -> name.equals(b.getText())).findFirst().orElseThrow();
    }
    private static JTextArea area(PreviewEditor editor, String name) {
        return find(editor.getComponent(), JTextArea.class).filter(a -> name.equals(a.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow();
    }
    private static String status(PreviewEditor editor) {
        return find(editor.getComponent(), JLabel.class).filter(l -> "Preview status".equals(l.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow().getText();
    }
    private static <T extends Component> Stream<T> find(Component component, Class<T> type) {
        Stream<T> current = type.isInstance(component) ? Stream.of(type.cast(component)) : Stream.empty();
        return component instanceof Container parent ? Stream.concat(current, Arrays.stream(parent.getComponents()).flatMap(c -> find(c, type))) : current;
    }
}
