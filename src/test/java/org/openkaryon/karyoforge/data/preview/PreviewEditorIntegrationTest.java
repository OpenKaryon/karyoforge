package org.openkaryon.karyoforge.data.preview;

import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.FileEditorProvider;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.FileEditorManagerTestCase;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import org.openkaryon.karyoforge.biology.preview.BiologyPreviewProvider;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JTable;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.stream.Stream;

public final class PreviewEditorIntegrationTest extends FileEditorManagerTestCase {
    private static LightProjectDescriptor descriptor;

    @Override protected LightProjectDescriptor getProjectDescriptor() {
        if (descriptor == null) {
            LightProjectDescriptor nativeDescriptor = super.getProjectDescriptor();
            descriptor = new LightProjectDescriptor() {
                @Override public OpenProjectTask getOpenProjectOptions() { return nativeDescriptor.getOpenProjectOptions(); }
            };
        }
        return descriptor;
    }

    @Override protected TempDirTestFixture createTempDirTestFixture() { return new TempDirTestFixtureImpl(); }

    public void testRegisteredViewerAndNativeTextEditorShareAnOpenedCsv() throws Exception {
        var file = myFixture.getTempDirFixture().createFile("actual.csv", "id,metric\n01,0005\n");
        var manager = FileEditorManager.getInstance(getProject());
        try {
            var editors = manager.openFile(file, true);
            var preview = Arrays.stream(editors).filter(PreviewEditor.class::isInstance)
                    .map(PreviewEditor.class::cast).findFirst().orElseThrow();
            var text = Arrays.stream(editors).filter(TextEditor.class::isInstance)
                    .map(TextEditor.class::cast).findFirst().orElseThrow();
            if (manager.getSelectedEditor(file) != preview) manager.setSelectedEditor(file, DelimitedPreviewProvider.ID);
            var table = (JTable) preview.getPreferredFocusedComponent();
            PlatformTestUtil.waitWithEventsDispatching("Preview displays the saved record", () -> table.getRowCount() == 1, 20);
            assertEquals("0005", table.getValueAt(0, 1));
            assertFalse(table.isCellEditable(0, 1));
            assertEquals("id,metric\n01,0005\n", text.getEditor().getDocument().getText());
            assertEquals("id,metric\n01,0005\n", Files.readString(file.toNioPath()));
        } finally { manager.closeFile(file); }
    }

    public void testPreviewDoesNotCreateADocumentAndRequiresReloadAfterAnEdit() throws Exception {
        String original = "id\tvalue\n" + "old\t001\n".repeat(201);
        var file = myFixture.getTempDirFixture().createFile("changes.tsv", original);
        var provider = FileEditorProvider.EP_FILE_EDITOR_PROVIDER.getExtensionList().stream()
                .filter(DelimitedPreviewProvider.class::isInstance).findFirst().orElseThrow();
        var editor = (PreviewEditor) provider.createEditor(getProject(), file);
        try {
            var manager = FileDocumentManager.getInstance();
            assertNull(manager.getCachedDocument(file));
            editor.selectNotify();
            var table = (JTable) editor.getPreferredFocusedComponent();
            PlatformTestUtil.waitWithEventsDispatching("First page loaded", () -> table.getRowCount() == 200, 20);
            assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(editor));
            assertNull(manager.getCachedDocument(file));
            var document = manager.getDocument(file);
            assertNotNull(document);
            WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText("id\tvalue\nnew\t002\n"));
            button(editor, "Next page").doClick();
            assertTrue(status(editor).contains("Save the Text editor"));
            assertEquals(original, Files.readString(file.toNioPath()));
            manager.saveDocument(document);
            button(editor, "Next page").doClick();
            PlatformTestUtil.waitWithEventsDispatching("Paging rejects the edited version", () -> status(editor).contains("source file changed"), 20);
            assertEquals("old", table.getValueAt(0, 0));
            button(editor, "Reload preview").doClick();
            PlatformTestUtil.waitWithEventsDispatching("Reload shows the current saved record", () -> table.getRowCount() == 1, 20);
            assertEquals("new", table.getValueAt(0, 0));
        } finally { Disposer.dispose(editor); }
    }

    public void testStoppedAndDisposedReadsCannotPublishAStalePage() throws Exception {
        String key = "intellij.progress.task.ignoreHeadless";
        String previous = System.getProperty(key);
        System.setProperty(key, "true");
        try {
            var file = myFixture.getTempDirFixture().createFile("stop.csv", "id,value\n" + "012,x\n".repeat(201));
            var editor = (PreviewEditor) new DelimitedPreviewProvider().createEditor(getProject(), file);
            try {
                var table = (JTable) editor.getPreferredFocusedComponent();
                editor.selectNotify();
                assertTrue(button(editor, "Stop reading").isEnabled());
                button(editor, "Stop reading").doClick(0);
                assertEquals("Reading stopped.", status(editor));
                assertEquals(0, table.getRowCount());
                button(editor, "Reload preview").doClick(0);
                PlatformTestUtil.waitWithEventsDispatching("Replacement read completes", () -> table.getRowCount() == 200, 20);
                button(editor, "Next page").doClick(0);
                Disposer.dispose(editor);
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
                assertFalse(editor.isValid());
                assertEquals(200, table.getRowCount());
            } finally {
                if (editor.isValid()) Disposer.dispose(editor);
            }
        } finally {
            if (previous == null) System.clearProperty(key);
            else System.setProperty(key, previous);
        }
    }

    public void testVcfOffersMetadataWithoutReplacingNativeTextAndRecognizesCompressedFiles() throws Exception {
        String header = "##fileformat=VCFv4.3\n#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\n";
        var file = myFixture.getTempDirFixture().createFile("native.vcf", header + "chr1\t17\t.\tA\tC\t.\tPASS\t.\n");
        var compressed = myFixture.getTempDirFixture().createFile("not-plain.vcf.gz", "");
        var provider = FileEditorProvider.EP_FILE_EDITOR_PROVIDER.getExtensionList().stream()
                .filter(BiologyPreviewProvider.class::isInstance).findFirst().orElseThrow();
        assertTrue(provider.accept(getProject(), compressed));
        var manager = FileEditorManager.getInstance(getProject());
        try {
            var editors = manager.openFile(file, true);
            assertTrue(Arrays.stream(editors).anyMatch(TextEditor.class::isInstance));
            var preview = Arrays.stream(editors).filter(PreviewEditor.class::isInstance)
                    .map(PreviewEditor.class::cast).findFirst().orElseThrow();
            if (manager.getSelectedEditor(file) != preview) manager.setSelectedEditor(file, BiologyPreviewProvider.ID);
            var table = (JTable) preview.getPreferredFocusedComponent();
            PlatformTestUtil.waitWithEventsDispatching("VCF appears in the native preview", () -> table.getRowCount() == 1, 20);
            assertEquals("17", table.getValueAt(0, 1));
            button(preview, "Metadata / headers").doClick();
            assertTrue(button(preview, "Record details").isVisible());
            assertEquals(header + "chr1\t17\t.\tA\tC\t.\tPASS\t.\n", Files.readString(file.toNioPath()));
        } finally { manager.closeFile(file); }
    }

    public void testAnnotationFormatsKeepNativeTextAndOriginalCoordinates() throws Exception {
        String[] names = {"actual.gff3", "actual.gtf", "actual.bed"};
        String[] sources = {"##gff-version 3\nchr1\ts\tgene\t1\t9\t.\t+\t.\tID=gene1\n",
                "# retained GTF\nchr1\ts\texon\t0004\t9\t.\t+\t0\tgene_id \"g1\";\n", "track name=owned\nchr1 0 9 interval\n"};
        String[] coordinates = {"1", "0004", "0"};
        var manager = FileEditorManager.getInstance(getProject());
        for (int index = 0; index < names.length; index++) {
            var file = myFixture.getTempDirFixture().createFile(names[index], sources[index]);
            try {
                var editors = manager.openFile(file, true);
                assertTrue(Arrays.stream(editors).anyMatch(TextEditor.class::isInstance));
                var preview = Arrays.stream(editors).filter(PreviewEditor.class::isInstance).map(PreviewEditor.class::cast).findFirst().orElseThrow();
                manager.setSelectedEditor(file, BiologyPreviewProvider.ID);
                var table = (JTable) preview.getPreferredFocusedComponent();
                PlatformTestUtil.waitWithEventsDispatching("The native annotation provider loads its record", () -> table.getRowCount() == 1, 20);
                assertEquals(coordinates[index], table.getValueAt(0, index == 2 ? 1 : 3));
                assertFalse(table.isCellEditable(0, 0));
                assertTrue(button(preview, "Metadata / headers").isVisible());
                assertEquals(sources[index], Files.readString(file.toNioPath()));
            } finally { manager.closeFile(file); }
        }
    }

    public void testAnnotationWarningsAndHeadersStayLiteralWithoutCreatingADocument() throws Exception {
        try (var listener = new java.net.ServerSocket(0)) {
            listener.setSoTimeout(150);
        String header = "# <html><img src=\"http://127.0.0.1:" + listener.getLocalPort() + "/never\"> literal header\n";
        String source = header + "chr1\ts\tgene\t0\t-1\t.\t+\t.\tliteral=value\n##FASTA\n>seq\nACGT\n";
        var file = myFixture.getTempDirFixture().createFile("warning.gff", source);
        var preview = (PreviewEditor) new BiologyPreviewProvider().createEditor(getProject(), file);
        try {
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
            preview.selectNotify();
            var table = (JTable) preview.getPreferredFocusedComponent();
            PlatformTestUtil.waitWithEventsDispatching("The feature warning appears", () -> table.getRowCount() == 1, 20);
            assertEquals("0", table.getValueAt(0, 3));
            var details = find(preview.getComponent(), javax.swing.JTextArea.class)
                    .filter(area -> "Preview record details".equals(area.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow();
            assertTrue(details.getText(), details.getText().contains("Invalid coordinate interval"));
            assertTrue(status(preview), status(preview).contains("Embedded GFF FASTA"));
            button(preview, "Metadata / headers").doClick();
            var metadata = find(preview.getComponent(), javax.swing.JTextArea.class)
                    .filter(area -> "Preview metadata".equals(area.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow();
            assertTrue(metadata.getText().contains("<html><img"));
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
            assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(preview));
            assertEquals(source, Files.readString(file.toNioPath()));
        } finally { Disposer.dispose(preview); }
            assertThrows(java.net.SocketTimeoutException.class, listener::accept);
        }
    }

    public void testSequenceGcAndWarningsRemainNativeAndReadOnly() throws Exception {
        String source = "> \nAC1?\n>empty\n";
        var file = myFixture.getTempDirFixture().createFile("warnings.fasta", source);
        var preview = (PreviewEditor) new BiologyPreviewProvider().createEditor(getProject(), file);
        try {
            preview.selectNotify();
            var table = (JTable) preview.getPreferredFocusedComponent();
            PlatformTestUtil.waitWithEventsDispatching("Sequence warnings and full GC appear", () -> table.getRowCount() == 2, 20);
            assertEquals("GC %", table.getColumnName(3));
            assertEquals("25.00", table.getValueAt(0, 3));
            var details = find(preview.getComponent(), javax.swing.JTextArea.class)
                    .filter(area -> "Preview record details".equals(area.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow();
            assertTrue(details.getText().contains("no identifier"));
            assertTrue(details.getText().contains("outside letters"));
            table.setRowSelectionInterval(1, 1);
            assertEquals("", table.getValueAt(1, 3));
            assertTrue(details.getText().contains("Empty FASTA"));
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
            assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(preview));
            assertEquals(source, Files.readString(file.toNioPath()));
        } finally { Disposer.dispose(preview); }
    }

    public void testFastqWarningsKeepLiteralQualityAndFullLengths() throws Exception {
        String source = "@read\nAC G\n+different\nI\t I\n";
        var file = myFixture.getTempDirFixture().createFile("warnings.fq", source);
        var preview = (PreviewEditor) new BiologyPreviewProvider().createEditor(getProject(), file);
        try {
            preview.selectNotify();
            var table = (JTable) preview.getPreferredFocusedComponent();
            PlatformTestUtil.waitWithEventsDispatching("FASTQ warnings retain the source values", () -> table.getRowCount() == 1, 20);
            assertEquals("4", table.getValueAt(0, 2));
            assertEquals("I\t I", table.getValueAt(0, 4));
            var details = find(preview.getComponent(), javax.swing.JTextArea.class)
                    .filter(area -> "Preview record details".equals(area.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow();
            assertTrue(details.getText().contains("Repeated + definition"));
            assertTrue(details.getText().contains("outside printable ASCII"));
            assertEquals(source, Files.readString(file.toNioPath()));
        } finally { Disposer.dispose(preview); }
    }

    public void testTabularLongFieldsAndLiteralQuoteWarningsStayReadOnly() throws Exception {
        String source = "id,value\n0001,a\"b" + "x".repeat(40000) + "\n";
        var file = myFixture.getTempDirFixture().createFile("clipped.csv", source);
        var preview = (PreviewEditor) new DelimitedPreviewProvider().createEditor(getProject(), file);
        try {
            preview.selectNotify();
            var table = (JTable) preview.getPreferredFocusedComponent();
            PlatformTestUtil.waitWithEventsDispatching("Clipped values remain literal and visible", () -> table.getRowCount() == 1, 20);
            assertEquals("0001", table.getValueAt(0, 0));
            assertEquals(4096, table.getValueAt(0, 1).toString().length());
            assertTrue(table.getValueAt(0, 1).toString().startsWith("a\"b"));
            var details = find(preview.getComponent(), javax.swing.JTextArea.class)
                    .filter(area -> "Preview record details".equals(area.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow();
            assertTrue(details.getText().contains("4 KiB"));
            assertTrue(details.getText().contains("unquoted CSV"));
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
            assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(preview));
            assertEquals(source, Files.readString(file.toNioPath()));
        } finally { Disposer.dispose(preview); }
    }

    public void testClippedTableHeadingsHaveWarningsOnEveryPage() throws Exception {
        String source = "h".repeat(5000) + ",other\n" + "01,value\n".repeat(201);
        var file = myFixture.getTempDirFixture().createFile("headers.csv", source);
        var preview = (PreviewEditor) new DelimitedPreviewProvider().createEditor(getProject(), file);
        try {
            preview.selectNotify();
            var table = (JTable) preview.getPreferredFocusedComponent();
            PlatformTestUtil.waitWithEventsDispatching("The header warning accompanies the first page", () -> table.getRowCount() == 200, 20);
            assertEquals(4096, table.getColumnName(0).length());
            assertTrue(status(preview).contains("4 KiB"));
            button(preview, "Next page").doClick(0);
            PlatformTestUtil.waitWithEventsDispatching("The saved header warning accompanies Next", () -> table.getRowCount() == 1, 20);
            assertTrue(status(preview).contains("4 KiB"));
            button(preview, "Previous page").doClick(0);
            PlatformTestUtil.waitWithEventsDispatching("Previous restores the same bounded heading", () -> table.getRowCount() == 200, 20);
            assertTrue(status(preview).contains("4 KiB"));
        } finally { Disposer.dispose(preview); }
    }

    public void testMalformedVcfRowsRetainValuesAndNativeWarnings() throws Exception {
        String source = "chr1\tzero\n";
        var file = myFixture.getTempDirFixture().createFile("malformed.vcf", source);
        var preview = (PreviewEditor) new BiologyPreviewProvider().createEditor(getProject(), file);
        try {
            preview.selectNotify();
            var table = (JTable) preview.getPreferredFocusedComponent();
            PlatformTestUtil.waitWithEventsDispatching("The malformed VCF row remains inspectable", () -> table.getRowCount() == 1, 20);
            assertEquals("zero", table.getValueAt(0, 1));
            assertTrue(status(preview).contains("no #CHROM"));
            var details = find(preview.getComponent(), javax.swing.JTextArea.class)
                    .filter(area -> "Preview record details".equals(area.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow();
            assertTrue(details.getText().contains("at least 8"));
            assertTrue(details.getText().contains("positive integer"));
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
            assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(preview));
            assertEquals(source, Files.readString(file.toNioPath()));
        } finally { Disposer.dispose(preview); }
    }

    private static JButton button(PreviewEditor editor, String name) {
        return find(editor.getComponent(), JButton.class).filter(button -> name.equals(button.getText())).findFirst().orElseThrow();
    }

    private static String status(PreviewEditor editor) {
        return find(editor.getComponent(), JLabel.class).filter(label -> "Preview status".equals(label.getAccessibleContext().getAccessibleName()))
                .findFirst().orElseThrow().getText();
    }

    private static <T extends Component> Stream<T> find(Component component, Class<T> type) {
        Stream<T> current = type.isInstance(component) ? Stream.of(type.cast(component)) : Stream.empty();
        if (component instanceof Container parent) {
            return Stream.concat(current, Arrays.stream(parent.getComponents()).flatMap(child -> find(child, type)));
        }
        return current;
    }
}
