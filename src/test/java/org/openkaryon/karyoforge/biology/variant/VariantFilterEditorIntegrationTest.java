package org.openkaryon.karyoforge.biology.variant;

import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.FileEditorManagerTestCase;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import org.openkaryon.karyoforge.biology.genome.GenomeEditor;
import org.openkaryon.karyoforge.data.preview.PreviewEditor;
import javax.swing.JComponent;
import javax.swing.table.DefaultTableCellRenderer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class VariantFilterEditorIntegrationTest extends FileEditorManagerTestCase {
    private static LightProjectDescriptor descriptor;
    private final List<VariantFilterEditor> created = new ArrayList<>();
    private String previousHeadless;
    @Override public void setUp() {super.setUp();previousHeadless = System.getProperty("intellij.progress.task.ignoreHeadless");System.setProperty("intellij.progress.task.ignoreHeadless", "true");}
    @Override protected LightProjectDescriptor getProjectDescriptor() {
        if (descriptor == null) {var original = super.getProjectDescriptor();descriptor = new LightProjectDescriptor() {@Override public OpenProjectTask getOpenProjectOptions() {return original.getOpenProjectOptions();}};}return descriptor;
    }
    @Override protected TempDirTestFixture createTempDirTestFixture() {return new TempDirTestFixtureImpl();}
    @Override protected void tearDown() throws Exception {try {for (var editor : created) if (editor.isValid()) Disposer.dispose(editor);}finally {if (previousHeadless == null) System.clearProperty("intellij.progress.task.ignoreHeadless");else System.setProperty("intellij.progress.task.ignoreHeadless", previousHeadless);super.tearDown();}}
    private VirtualFile source(String name) throws Exception {return myFixture.getTempDirFixture().createFile(name, "##fileformat=VCFv4.2\n#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\nchr1\t1\t.\tA\tC\t10\tPASS\t.\nchr1\t2\t.\tA\tG\t20\tLowQual\t.\n");}
    private VariantFilterEditor editor(VirtualFile file, VariantEditorBackend.Opener opener) {var editor = new VariantFilterEditor(getProject(), file, opener, new VariantFilterPresetSettings());created.add(editor);return editor;}
    private void done(CompletableFuture<Void> future) {PlatformTestUtil.waitWithEventsDispatching("Variant operation completes", future::isDone, 30);future.join();}
    private void idle(VariantFilterEditor editor) {PlatformTestUtil.waitWithEventsDispatching("Variant editor idle", () -> !editor.busy(), 30);}
    private void failed(CompletableFuture<Void> future) {PlatformTestUtil.waitWithEventsDispatching("Variant operation rejected", future::isDone, 30);assertTrue(future.isCompletedExceptionally());}
    public void testProviderAcceptsLocalPlainAndCompressedVcfWithoutReplacingExistingEditors() throws Exception {
        var provider = new VariantFilterEditorProvider();
        for (String name : List.of("a.vcf", "a.VCF.GZ", "a.vcf.bgz", "a.vcf.bgzf")) assertTrue(provider.accept(getProject(), source(name)));
        for (String name : List.of("a.bcf", "a.vcf.tbi", "a.bed", "a.gz")) assertFalse(provider.accept(getProject(), source(name)));
        assertFalse(provider.accept(getProject(), new LightVirtualFile("remote.vcf")));assertEquals(com.intellij.openapi.fileEditor.FileEditorPolicy.NONE, provider.getPolicy());
        var file = source("registered.vcf");var manager = FileEditorManager.getInstance(getProject());
        try {
            var editors = manager.openFile(file, true);assertTrue(Arrays.stream(editors).anyMatch(TextEditor.class::isInstance));assertTrue(Arrays.stream(editors).anyMatch(PreviewEditor.class::isInstance));assertTrue(Arrays.stream(editors).anyMatch(GenomeEditor.class::isInstance));
            var filter = Arrays.stream(editors).filter(VariantFilterEditor.class::isInstance).map(VariantFilterEditor.class::cast).findFirst().orElseThrow();assertFalse(filter.busy());assertEquals(0, filter.table().getRowCount());assertFalse(manager.getSelectedEditor(file) instanceof VariantFilterEditor);
            manager.setSelectedEditor(file, VariantFilterEditorProvider.ID);idle(filter);assertEquals(2, filter.matches());assertEquals(2, filter.table().getRowCount());assertFalse(filter.isModified());assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(filter));
            filter.condition().setText("FILTER = PASS");done(filter.applyFilter());assertEquals(1, filter.matches());assertEquals("1", filter.table().getValueAt(0, 1));
            filter.condition().setText("POS ~ '['");failed(filter.applyFilter());assertEquals(1, filter.matches());assertEquals("FILTER = PASS", filter.appliedFilter());assertTrue(filter.statusText().contains("last completed page"));
        }finally {manager.closeFile(file);}
    }
    public void testConstructionIsPassiveAndSelectionLoadsOnceOffTheUiThreadWithBoundedPages() throws Exception {
        var file = source("lazy.vcf");var opened = new AtomicInteger();var fake = new Fake();var editor = editor(file, (path, progress, check) -> {assertFalse(ApplicationManager.getApplication().isDispatchThread());opened.incrementAndGet();return fake;});
        assertNull(FileDocumentManager.getInstance().getCachedDocument(file));assertEquals(0, opened.get());assertEquals(0, editor.getDocuments().length);
        editor.selectNotify();idle(editor);assertEquals(1, opened.get());assertEquals(205, editor.matches());assertEquals(100, editor.table().getRowCount());editor.selectNotify();assertEquals(1, opened.get());
        done(editor.showPage(100));assertEquals("101", editor.table().getValueAt(0, 0));done(editor.showPage(200));assertEquals(5, editor.table().getRowCount());assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
    }
    public void testOrdinaryGzipUsesOwnedRuntimeWithoutCreatingATextDocumentAndRetainsSourceBytes() throws Exception {
        var plain = source("original.vcf");var file = myFixture.getTempDirFixture().createFile("compressed.vcf.gz", "");var bytes = new java.io.ByteArrayOutputStream();try (var zip = new java.util.zip.GZIPOutputStream(bytes)) {zip.write(Files.readAllBytes(plain.toNioPath()));}
        WriteAction.run(() -> file.setBinaryContent(bytes.toByteArray()));var editor = editor(file, VariantEditorBackend::open);assertNull(FileDocumentManager.getInstance().getCachedDocument(file));done(editor.reload());assertEquals(2, editor.matches());assertNull(FileDocumentManager.getInstance().getCachedDocument(file));assertTrue(Arrays.equals(bytes.toByteArray(), Files.readAllBytes(file.toNioPath())));
        var before = editor.table().getValueAt(0, 1);WriteAction.run(() -> file.setBinaryContent(new byte[]{1, 2, 3}));failed(editor.reload());assertEquals(before, editor.table().getValueAt(0, 1));assertEquals(2, editor.matches());
    }
    public void testUnsavedTextBlocksImportAndFilteringAndCompletedPageSurvivesTheRejection() throws Exception {
        var file = source("unsaved.vcf");var opened = new AtomicInteger();var editor = editor(file, (path, progress, check) -> {opened.incrementAndGet();return new Fake();});
        var document = FileDocumentManager.getInstance().getDocument(file);assertNotNull(document);WriteCommandAction.runWriteCommandAction(getProject(), () -> document.insertString(0, "unsaved"));failed(editor.reload());assertEquals(0, opened.get());assertTrue(editor.statusText().contains("Save the Text"));
        FileDocumentManager.getInstance().saveDocument(document);done(editor.reload());assertEquals(205, editor.matches());WriteCommandAction.runWriteCommandAction(getProject(), () -> document.insertString(0, "changed"));failed(editor.applyFilter());assertEquals(205, editor.matches());assertEquals(100, editor.table().getRowCount());
    }
    public void testLateReloadCancellationAndDisposalCloseOnlyTheirOwnCandidateAndKeepCompletedRows() throws Exception {
        var file = source("late.vcf");var first = new Fake();var late = new Fake();var entered = new AtomicBoolean();var release = new AtomicBoolean();var count = new AtomicInteger();
        var editor = editor(file, (path, progress, check) -> {if (count.getAndIncrement() == 0) return first;entered.set(true);while (!release.get()) java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);return late;});
        done(editor.reload());var pending = editor.reload();PlatformTestUtil.waitWithEventsDispatching("Late import entered", entered::get, 20);editor.stop();release.set(true);failed(pending);PlatformTestUtil.waitWithEventsDispatching("Abandoned candidate closed", late.closed::get, 20);assertFalse(first.closed.get());assertEquals(205, editor.matches());assertEquals(100, editor.table().getRowCount());
        Disposer.dispose(editor);assertTrue(first.closed.get());assertFalse(editor.isValid());
    }
    public void testClosingAnEditorDuringImportCannotAdoptItsLateCandidate() throws Exception {
        var fake = new Fake();var entered = new AtomicBoolean();var release = new AtomicBoolean();var editor = editor(source("disposed.vcf"), (path, progress, check) -> {entered.set(true);while (!release.get()) java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);return fake;});
        var pending = editor.reload();PlatformTestUtil.waitWithEventsDispatching("Import entered", entered::get, 20);Disposer.dispose(editor);release.set(true);failed(pending);PlatformTestUtil.waitWithEventsDispatching("Disposed candidate closed", fake.closed::get, 20);assertEquals(0, editor.matches());
    }
    public void testSourceChangeDuringImportRejectsTheNewSnapshotAndRetainsTheOldPage() throws Exception {
        var file = source("changed.vcf");var old = new Fake();var candidate = new Fake();var entered = new AtomicBoolean();var release = new AtomicBoolean();var count = new AtomicInteger();var editor = editor(file, (path, progress, check) -> {if (count.getAndIncrement() == 0) return old;entered.set(true);while (!release.get()) java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);return candidate;});
        done(editor.reload());var pending = editor.reload();PlatformTestUtil.waitWithEventsDispatching("Reload entered", entered::get, 20);WriteAction.run(() -> file.setBinaryContent("changed".getBytes(java.nio.charset.StandardCharsets.UTF_8)));release.set(true);failed(pending);assertTrue(candidate.closed.get());assertFalse(old.closed.get());assertEquals(100, editor.table().getRowCount());assertTrue(editor.statusText().contains("source changed"));
    }
    public void testNativePresetControlsSaveAndRemoveAndRenderUntrustedNamesAsLiteralText() throws Exception {
        var file = source("presets.vcf");var editor = editor(file, (path, progress, check) -> new Fake());done(editor.reload());assertEquals(9, editor.presets().size());assertTrue(editor.presets().stream().anyMatch(box -> !box.isEnabled()));
        editor.condition().setText("POS > 100");var saved = editor.savePreset("<html><img src='https://invalid.example/preset'>");var box = editor.presets().stream().filter(item -> item.getText().equals(saved.name())).findFirst().orElseThrow();assertTrue(box.isEnabled());assertEquals(Boolean.TRUE, box.getClientProperty("html.disable"));box.setSelected(true);editor.condition().setText("POS < 200");done(editor.applyFilter());assertEquals("(POS > 100) and (POS < 200)", editor.appliedFilter());editor.removePreset(saved.id());assertEquals(9, editor.presets().size());
    }
    public void testColumnChoicePageChangesLiteralCellsAndClippedDetailsKeepTheirOwnership() throws Exception {
        var editor = editor(source("columns.vcf"), (path, progress, check) -> new Fake());done(editor.reload());done(editor.showColumns(new int[]{2, 0}));assertEquals("<html>column", editor.table().getColumnName(0));assertEquals(2, editor.table().getColumnCount());
        editor.table().moveColumn(0, 1);done(editor.showPage(100));assertEquals("POS", editor.table().getColumnName(0));assertEquals("101", editor.table().getValueAt(0, 0));editor.table().setRowSelectionInterval(0, 0);assertTrue(editor.detailsText().contains("Source record 101"));assertTrue(editor.detailsText().contains("[clipped to 4 KiB]"));
        var renderer = editor.table().getDefaultRenderer(Object.class);var cell = renderer.getTableCellRendererComponent(editor.table(), "<html><img src='https://invalid.example/cell'>", false, false, 0, 0);assertEquals(Boolean.TRUE, ((JComponent) cell).getClientProperty("html.disable"));assertNull(((JComponent) cell).getClientProperty("html"));assertTrue(editor.table().getTableHeader().getDefaultRenderer() instanceof DefaultTableCellRenderer);
        failed(editor.showColumns(new int[]{0, 0}));failed(editor.showColumns(new int[0]));failed(editor.showPage(206));assertEquals(2, editor.table().getColumnCount());assertEquals("101", editor.table().getValueAt(0, 0));
    }
    public void testNativePresetDialogPreservesIndependentMultilineAndUnicodeAlternatives() throws Exception {
        var preset = new VariantFilterPresets.Preset("custom-dialog", "Unicode 🧬", List.of("POS > 1\nand\nPOS < 10", "NOTE ~ '['"));var dialog = new VariantPresetDialog(getProject(), preset);
        try {assertEquals(preset, dialog.edited());dialog.removeAlternative(0);assertEquals(List.of("NOTE ~ '['"), dialog.edited().expressions());dialog.removeAlternative(0);assertEquals(1, dialog.edited().expressions().size());assertEquals(preset.id(), dialog.edited().id());}finally {Disposer.dispose(dialog.getDisposable());}
    }
    public void testReloadRefreshesHeaderNamesEvenWhenVisibleColumnIndicesAreUnchanged() throws Exception {
        var first = new Fake();var second = new Fake();second.lastName = "Renamed annotation";var count = new AtomicInteger();var editor = editor(source("headers.vcf"), (path, progress, check) -> count.getAndIncrement() == 0 ? first : second);
        done(editor.reload());done(editor.showColumns(new int[]{0, 1, 2}));assertEquals("<html>column", editor.table().getColumnName(2));done(editor.reload());done(editor.showColumns(new int[]{0, 1, 2}));assertEquals("Renamed annotation", editor.table().getColumnName(2));assertTrue(first.closed.get());assertFalse(second.closed.get());
    }
    public void testStoppingAFilterReclaimsItsLateSelectionAndRetainsTheAcceptedPage() throws Exception {
        var fake = new Fake();var editor = editor(source("cancel-filter.vcf"), (path, progress, check) -> fake);done(editor.reload());fake.block = true;editor.condition().setText("POS > 10");var pending = editor.applyFilter();PlatformTestUtil.waitWithEventsDispatching("Controlled filter entered", fake.entered::get, 20);
        editor.stop();fake.allow.set(true);failed(pending);PlatformTestUtil.waitWithEventsDispatching("Late selection released", () -> fake.released.get() == 1, 20);assertEquals("", editor.appliedFilter());assertEquals(205, editor.matches());assertEquals(100, editor.table().getRowCount());assertFalse(fake.closed.get());
    }
    public void testRealWorkerUsesPopulatedAnnotationAndSampleDefaultsAndReloadRestoresThem() throws Exception {
        String source;try (var input = getClass().getResourceAsStream("/variant/annotated.vcf")) {assertNotNull(input);source = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);}
        var file = myFixture.getTempDirFixture().createFile("default-annotation.vcf", source);var editor = editor(file, VariantEditorBackend::open);done(editor.reload());
        var expected = List.of("CHROM", "POS", "REF", "ALT", "SYMBOL", "Consequence", "IMPACT", "HGVSp", "gnomAD_max_AF", "SpliceAI_max", "CADD_PHRED", "S1:DP", "S2:DP", "S1:Zygosity", "S1:VAF", "S2:Zygosity", "S2:VAF");
        assertEquals(expected, java.util.stream.IntStream.range(0, editor.table().getColumnCount()).mapToObj(editor.table()::getColumnName).toList());
        done(editor.showColumns(new int[]{2, 6}));assertEquals("ID", editor.table().getColumnName(0));assertEquals("FILTER", editor.table().getColumnName(1));editor.condition().setText("POS > 100");done(editor.applyFilter());assertEquals(3, editor.matches());
        done(editor.reload());assertEquals(expected, java.util.stream.IntStream.range(0, editor.table().getColumnCount()).mapToObj(editor.table()::getColumnName).toList());assertEquals(4, editor.matches());assertEquals(source, Files.readString(file.toNioPath()));
    }
    private static final class Fake implements VariantEditorBackend {
        final AtomicBoolean closed = new AtomicBoolean();final UUID cache = UUID.randomUUID();
        final AtomicBoolean entered = new AtomicBoolean(), allow = new AtomicBoolean();final AtomicInteger released = new AtomicInteger();volatile boolean block;String lastName = "<html>column";
        @Override public VariantRuntime.Summary summary() {return new VariantRuntime.Summary(205, false, 0, null, false, List.of(new VariantRuntime.Column("POS", VariantSchema.Kind.NUMBER, 205, "Position", false, false), new VariantRuntime.Column("NOTE", VariantSchema.Kind.TEXT, 205, "Note", false, false), new VariantRuntime.Column(lastName, VariantSchema.Kind.TEXT, 205, "Literal", false, false)));}
        @Override public VariantSelection.Handle select(String expression, Runnable check) {check.run();if (block) {entered.set(true);while (!allow.get()) java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);}return new VariantSelection.Handle(cache, UUID.randomUUID(), 205, 205, expression);}
        @Override public VariantRuntime.FilteredPage page(VariantSelection.Handle selection, int first, int[] columns, Runnable check) {
            check.run();var rows = new ArrayList<VariantRuntime.Row>();int next = Math.min(205, first + 100);for (int index = first; index < next; index++) {int source = index;rows.add(new VariantRuntime.Row(index, Arrays.stream(columns).mapToObj(column -> new VariantRuntime.Cell(column == 0 ? Integer.toString(source + 1) : "<html>literal", column == 2)).toList(), "Transcript note", false));}return new VariantRuntime.FilteredPage(selection, first, next, columns, rows);
        }
        @Override public void release(VariantSelection.Handle selection) {released.incrementAndGet();}
        @Override public void close() {closed.set(true);}
    }
}
