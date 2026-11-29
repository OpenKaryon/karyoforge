package org.openkaryon.karyoforge.biology.variant;

import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.FileEditorManagerTestCase;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class VariantDetailsEditorIntegrationTest extends FileEditorManagerTestCase {
    private static LightProjectDescriptor descriptor;private String headless;private final List<VariantFilterEditor> created = new ArrayList<>();
    @Override protected LightProjectDescriptor getProjectDescriptor() {if (descriptor == null) {var original = super.getProjectDescriptor();descriptor = new LightProjectDescriptor() {@Override public OpenProjectTask getOpenProjectOptions() {return original.getOpenProjectOptions();}};}return descriptor;}
    @Override protected TempDirTestFixture createTempDirTestFixture() {return new TempDirTestFixtureImpl();}
    @Override public void setUp() {super.setUp();headless = System.getProperty("intellij.progress.task.ignoreHeadless");System.setProperty("intellij.progress.task.ignoreHeadless", "true");}
    @Override protected void tearDown() throws Exception {try {for (var editor : created) if (editor.isValid()) Disposer.dispose(editor);}finally {if (headless == null) System.clearProperty("intellij.progress.task.ignoreHeadless");else System.setProperty("intellij.progress.task.ignoreHeadless", headless);super.tearDown();}}
    private VirtualFile source() throws Exception {return myFixture.getTempDirFixture().createFile("details-" + UUID.randomUUID() + ".vcf", new String(VariantStoreTest.fixture(), java.nio.charset.StandardCharsets.UTF_8));}
    private VariantFilterEditor editor(VirtualFile file, VariantEditorBackend.Opener opener) {var editor = new VariantFilterEditor(getProject(), file, opener, new VariantFilterPresetSettings());created.add(editor);return editor;}
    private void done(CompletableFuture<Void> future) {PlatformTestUtil.waitWithEventsDispatching("Variant details complete", future::isDone, 40);future.join();}
    private void failed(CompletableFuture<Void> future) {PlatformTestUtil.waitWithEventsDispatching("Variant details reject stale work", future::isDone, 40);assertTrue(future.isCompletedExceptionally());}
    private void waitFor(AtomicBoolean condition) {PlatformTestUtil.waitWithEventsDispatching("Controlled detail request advances", condition::get, 20);}
    private CompletableFuture<Void> select(VariantFilterEditor editor, int row) {editor.table().setRowSelectionInterval(row, row);return editor.detailsView().completion();}
    public void testRealWorkerIncludesHiddenFieldsAndTranscriptNotesFromTheSortedSourceRow() throws Exception {
        var editor = editor(source(), VariantEditorBackend::open);assertEquals("", editor.detailsText());assertFalse(editor.detailsView().busy());done(editor.reload());done(editor.showColumns(new int[]{1}));done(editor.sortBy(1, false));done(select(editor, 0));
        assertTrue(editor.detailsText().contains("Source record 4\n"));assertTrue(editor.detailsText().contains("ID: model-four\n"));assertTrue(editor.detailsText().contains("NOTE: unclassified\n"));assertTrue(editor.detailsText().contains("S2:Zygosity: partial\n"));assertFalse(editor.detailsText().contains("S1:VAF:"));assertEquals(1, editor.table().getColumnCount());
        done(editor.sortBy(1, true));done(select(editor, 0));assertTrue(editor.detailsText().contains("ID: model-one\n"));assertTrue(editor.detailsText().contains("SYMBOL: GENE_B\n"));assertTrue(editor.detailsText().contains("MANE_SELECT"));assertTrue(editor.detailsText().indexOf("MANE_SELECT") < editor.detailsText().indexOf("CHROM:"));assertFalse(editor.detailsText().contains("model-four"));
    }
    public void testLateOldRowCannotReplaceANewerSelectedRowAndReadsStayOffEdt() throws Exception {
        var fake = new Fake();fake.blockRow = 0;var editor = editor(source(), (a,b,c) -> fake);done(editor.reload());var old = select(editor, 0);waitFor(fake.entered);done(select(editor, 1));assertTrue(editor.detailsText().contains("Source record 2\n"));assertTrue(editor.detailsText().contains("fresh-row2-field1"));fake.allow.set(true);failed(old);waitFor(fake.finished);assertTrue(editor.detailsText().contains("Source record 2\n"));assertFalse(editor.detailsText().contains("fresh-row1"));
    }
    public void testReloadWithTheSameViewOrdinalCannotAdoptTheOldOwnerDetails() throws Exception {
        var old = new Fake();old.marker = "old";old.blockRow = 0;var fresh = new Fake();var opens = new AtomicInteger();var editor = editor(source(), (a,b,c) -> opens.getAndIncrement() == 0 ? old : fresh);done(editor.reload());var pending = select(editor, 0);waitFor(old.entered);done(editor.reload());assertTrue(old.closed.get());done(select(editor, 0));old.allow.set(true);failed(pending);waitFor(old.finished);assertTrue(editor.detailsText().contains("fresh-row1-field1"));assertFalse(editor.detailsText().contains("old-row"));
    }
    public void testStopAndFailedNextPageRetainTheCompletedDetailPageAndItsNavigation() throws Exception {
        var fake = new Fake();var editor = editor(source(), (a,b,c) -> fake);done(editor.reload());done(select(editor, 0));String completed = editor.detailsText();assertTrue(completed.contains("HIDDEN63:"));assertFalse(completed.contains("HIDDEN64:"));fake.blockCursor = 64;
        var stopped = editor.detailsView().next();waitFor(fake.entered);editor.stop();fake.allow.set(true);failed(stopped);waitFor(fake.finished);assertEquals(completed, editor.detailsText());assertEquals(2, editor.matches());
        fake.blockCursor = -1;fake.failCursor = 64;failed(editor.detailsView().next());assertEquals(completed, editor.detailsText());assertTrue(editor.detailsView().status().contains("Controlled detail failure"));fake.failCursor = -1;done(editor.detailsView().next());assertTrue(editor.detailsText().contains("HIDDEN79:"));assertFalse(editor.detailsText().contains("HIDDEN63:"));done(editor.detailsView().previous());assertEquals(completed, editor.detailsText());
    }
    public void testUnsavedTextRejectsDetailsBeforeStartingTheBackend() throws Exception {
        var file = source();var fake = new Fake();var editor = editor(file, (a,b,c) -> fake);done(editor.reload());var document = FileDocumentManager.getInstance().getDocument(file);assertNotNull(document);WriteCommandAction.runWriteCommandAction(getProject(), () -> document.insertString(0, "unsaved"));failed(select(editor, 0));assertEquals(0, fake.calls.get());assertEquals("", editor.detailsText());assertTrue(editor.detailsView().status().contains("Save Text"));assertEquals(2, editor.matches());
    }
    public void testUnsavedChangesDuringAReadRejectTheCompletion() throws Exception {
        var file = source();var fake = new Fake();fake.blockRow = 0;var editor = editor(file, (a,b,c) -> fake);done(editor.reload());var pending = select(editor, 0);waitFor(fake.entered);var document = FileDocumentManager.getInstance().getDocument(file);WriteCommandAction.runWriteCommandAction(getProject(), () -> document.insertString(0, "unsaved"));fake.allow.set(true);failed(pending);assertEquals("", editor.detailsText());assertTrue(editor.detailsView().status().contains("source changed"));
    }
    public void testSavedSourceChangesAndDisposalRejectLateCompletions() throws Exception {
        for (boolean close : List.of(false, true)) {var file = source();var fake = new Fake();fake.blockRow = 0;var editor = editor(file, (a,b,c) -> fake);done(editor.reload());var pending = select(editor, 0);waitFor(fake.entered);if (close) Disposer.dispose(editor);else WriteAction.run(() -> file.setBinaryContent("changed".getBytes(java.nio.charset.StandardCharsets.UTF_8)));fake.allow.set(true);failed(pending);waitFor(fake.finished);assertEquals("", editor.detailsText());assertEquals(close, fake.closed.get());}
    }
    public void testMainFilteringCancelsDetailsWithoutReplacingTheCompletedTableWithLateFields() throws Exception {
        var fake = new Fake();fake.blockRow = 0;var editor = editor(source(), (a,b,c) -> fake);done(editor.reload());var pending = select(editor, 0);waitFor(fake.entered);editor.condition().setText("POS > 0");done(editor.applyFilter());fake.allow.set(true);failed(pending);waitFor(fake.finished);assertEquals("", editor.detailsText());assertEquals(2, editor.matches());assertEquals("POS > 0", editor.appliedFilter());
    }
    public void testFailedMainOperationsRetainTheCompletedDetailPageAndSourceIdentity() throws Exception {
        var fake = new Fake();var editor = editor(source(), (a,b,c) -> fake);done(editor.reload());done(select(editor, 0));String completed = editor.detailsText();fake.failSelection = true;editor.condition().setText("POS > 0");failed(editor.applyFilter());assertEquals(completed, editor.detailsText());assertEquals(2, editor.matches());assertEquals(1, fake.calls.get());
    }
    public void testVariableDetailRangesRestoreEveryPreviousCursorWithoutAssumingAFieldStride() throws Exception {
        var fake = new Fake();fake.irregular = true;var editor = editor(source(), (a,b,c) -> fake);done(editor.reload());done(select(editor, 0));assertTrue(editor.detailsText().contains("HIDDEN9:"));assertFalse(editor.detailsText().contains("HIDDEN10:"));done(editor.detailsView().next());assertTrue(editor.detailsText().contains("HIDDEN29:"));assertFalse(editor.detailsText().contains("HIDDEN30:"));done(editor.detailsView().next());assertTrue(editor.detailsText().contains("HIDDEN79:"));done(editor.detailsView().previous());assertTrue(editor.detailsText().contains("HIDDEN29:"));assertFalse(editor.detailsText().contains("HIDDEN30:"));done(editor.detailsView().previous());assertTrue(editor.detailsText().contains("HIDDEN9:"));assertFalse(editor.detailsText().contains("HIDDEN10:"));
    }
    public void testASelectionMadeDuringExportLoadsItsDetailsWhenTheMainOperationCompletes() throws Exception {
        var fake = new Fake();var editor = editor(source(), (a,b,c) -> fake);done(editor.reload());done(select(editor, 0));String completed = editor.detailsText();var exporting = editor.export(java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "controlled-details.tsv"), VariantExport.Format.TSV);waitFor(fake.exportEntered);editor.table().setRowSelectionInterval(1, 1);assertEquals("", editor.detailsText());assertEquals(1, fake.calls.get());fake.allowExport.set(true);done(exporting);done(editor.detailsView().completion());assertTrue(editor.detailsText().contains("Source record 2\n"));assertTrue(editor.detailsText().contains("fresh-row2-field1"));assertFalse(completed.equals(editor.detailsText()));assertEquals(2, fake.calls.get());
    }
    private static final class Fake implements VariantEditorBackend {
        final UUID cache = UUID.randomUUID();final AtomicBoolean entered = new AtomicBoolean(), allow = new AtomicBoolean(), finished = new AtomicBoolean(), closed = new AtomicBoolean();final AtomicBoolean exportEntered = new AtomicBoolean(), allowExport = new AtomicBoolean();final AtomicInteger calls = new AtomicInteger();int blockRow = -1, blockCursor = -1, failCursor = -1;String marker = "fresh";boolean failSelection, irregular;
        @Override public VariantRuntime.Summary summary() {var columns = new ArrayList<VariantRuntime.Column>();for (int index = 0; index < 80; index++) columns.add(new VariantRuntime.Column(index == 0 ? "POS" : "HIDDEN" + index, VariantSchema.Kind.TEXT, 2, "", false, false));return new VariantRuntime.Summary(2, false, 0, null, false, columns);}
        @Override public VariantSelection.Handle select(String expression, Runnable check) throws IOException {check.run();if (failSelection) throw new IOException("Controlled filter failure");return new VariantSelection.Handle(cache, UUID.randomUUID(), 2, 2, expression);}
        @Override public VariantRuntime.FilteredPage page(VariantSelection.Handle selection, int first, int[] columns, Runnable check) {check.run();var rows = new ArrayList<VariantRuntime.Row>();for (int row = first; row < 2; row++) {int source = row;rows.add(new VariantRuntime.Row(row, Arrays.stream(columns).mapToObj(column -> new VariantRuntime.Cell(Integer.toString(source + 1), false)).toList(), null, false));}return new VariantRuntime.FilteredPage(selection, first, 2, columns, rows);}
        @Override public VariantDetails.Page details(VariantDetails.Query query, Runnable check) throws IOException {
            assertFalse(ApplicationManager.getApplication().isDispatchThread());calls.incrementAndGet();boolean blocking = query.row() == blockRow || query.firstColumn() == blockCursor;
            try {if (blocking) {entered.set(true);while (!allow.get()) java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);}if (query.firstColumn() == failCursor) throw new IOException("Controlled detail failure");int span = irregular ? query.firstColumn() == 0 ? 10 : query.firstColumn() == 10 ? 20 : 50 : 64;int next = Math.min(80, query.firstColumn() + span);var fields = new ArrayList<VariantDetails.Field>();for (int column = query.firstColumn(); column < next; column++) fields.add(new VariantDetails.Field(column, marker + "-row" + (query.row() + 1) + "-field" + column, false));return new VariantDetails.Page(query, 2, 80, next, "Transcript note", false, fields);}finally {if (blocking) finished.set(true);}
        }
        @Override public VariantExport.Result export(VariantSelection.Handle selection, VariantOrder.Handle order, int[] columns, VariantExport.Format format, java.nio.file.Path target, Runnable check, Runnable beforePublish) {exportEntered.set(true);while (!allowExport.get()) {check.run();java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);}check.run();beforePublish.run();return new VariantExport.Result(2, 0, "00".repeat(32));}
        @Override public void release(VariantSelection.Handle selection) {}
        @Override public void close() {closed.set(true);}
    }
}
