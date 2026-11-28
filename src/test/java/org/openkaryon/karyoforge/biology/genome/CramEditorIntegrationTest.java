package org.openkaryon.karyoforge.biology.genome;

import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.FileEditorManagerTestCase;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.intellij.util.ui.UIUtil;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CramEditorIntegrationTest extends FileEditorManagerTestCase {
    private static LightProjectDescriptor descriptor;
    @Override protected LightProjectDescriptor getProjectDescriptor() {
        if (descriptor == null) {
            var nativeDescriptor = super.getProjectDescriptor();
            descriptor = new LightProjectDescriptor() {
                @Override public OpenProjectTask getOpenProjectOptions() { return nativeDescriptor.getOpenProjectOptions(); }
            };
        }
        return descriptor;
    }
    @Override protected TempDirTestFixture createTempDirTestFixture() { return new TempDirTestFixtureImpl(); }

    private VirtualFile source(String name) throws Exception {
        var file = myFixture.getTempDirFixture().createFile(name, "");WriteAction.run(() -> file.setBinaryContent(CramLocusReaderTest.resource("alignment.cram")));
        Path index = Path.of(file.toNioPath() + ".crai");Files.write(index, CramLocusReaderTest.resource("alignment.cram.crai"));Files.setLastModifiedTime(index, Files.getLastModifiedTime(file.toNioPath()));return file;
    }
    private VirtualFile reference(String name, boolean compressed) throws Exception {
        String resource = compressed ? "reference.fa.bgz" : "reference.fa";var file = myFixture.getTempDirFixture().createFile(name, "");
        WriteAction.run(() -> file.setBinaryContent(CramLocusReaderTest.resource(resource)));
        for (String suffix : compressed ? List.of(".fai", ".gzi") : List.of(".fai")) {
            Path index = Path.of(file.toNioPath() + suffix);Files.write(index, CramLocusReaderTest.resource(resource + suffix));Files.setLastModifiedTime(index, Files.getLastModifiedTime(file.toNioPath()));
        }return file;
    }
    private TextFieldWithBrowseButton selector(GenomeEditor editor) {
        var field = UIUtil.findComponentOfType(editor.getComponent(), TextFieldWithBrowseButton.class);assertNotNull(field);return field;
    }
    private GenomeResult completed(CompletableFuture<GenomeResult> result) {
        PlatformTestUtil.waitWithEventsDispatching("Explicit CRAM query completes", result::isDone, 30);return result.join();
    }
    private void rejected(CompletableFuture<GenomeResult> result) {
        PlatformTestUtil.waitWithEventsDispatching("Rejected CRAM query completes", result::isDone, 30);assertTrue(result.isCompletedExceptionally());
    }
    public void testRegisteredCramRequiresAnExplicitReferenceAndPreservesSourceDocuments() throws Exception {
        var file = source("registered.cram");var manager = FileEditorManager.getInstance(getProject());byte[] before = Files.readAllBytes(file.toNioPath());
        try {
            var editor = Arrays.stream(manager.openFile(file, true)).filter(GenomeEditor.class::isInstance).map(GenomeEditor.class::cast).findFirst().orElseThrow();
            manager.setSelectedEditor(file, GenomeEditorProvider.ID);assertEquals(0, editor.tracks().getRecordCount());assertEquals(0, GenomeProcess.activeChildren());
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));assertEquals(0, editor.getDocuments().length);assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(editor));
            rejected(editor.queryLocus("chr1:10-12"));assertTrue(editor.statusText(), editor.statusText().contains("explicitly selected"));assertEquals(0, GenomeProcess.activeChildren());
            for (boolean compressed : List.of(false, true)) {
                var ref = reference(compressed ? "selected.fa.bgz" : "selected.fa", compressed);selector(editor).setText(ref.getPath());
                assertEquals(2, completed(editor.queryLocus("chr1:10-12")).items().size());assertEquals("read1", editor.tracks().getSelectedName());
                assertTrue(editor.statusText(), editor.statusText().contains("Last completed reference: " + ref.toNioPath().toAbsolutePath().normalize()));
                assertNull(FileDocumentManager.getInstance().getCachedDocument(ref));assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
            }
            assertTrue(Arrays.equals(before, Files.readAllBytes(file.toNioPath())));assertEquals(0, GenomeProcess.activeChildren());
        } finally { manager.closeFile(file); }
    }
    public void testUnsavedReferenceAndDeletedCraiKeepTheCompletedTrack() throws Exception {
        VirtualFile file = source("reference-state.cram"),ref = reference("editable.fa", false);var editor = new GenomeEditor(getProject(), file);
        try {
            selector(editor).setText(ref.getPath());completed(editor.queryLocus("chr1:10-12"));byte[] before = Files.readAllBytes(ref.toNioPath());
            var documents = FileDocumentManager.getInstance();var document = documents.getDocument(ref);assertNotNull(document);
            WriteCommandAction.runWriteCommandAction(getProject(), () -> document.insertString(6, "A"));rejected(editor.queryLocus("chr1:10-12"));
            assertTrue(editor.statusText(), editor.statusText().contains("Save the reference Text editor"));assertEquals(2, editor.tracks().getRecordCount());assertTrue(Arrays.equals(before, Files.readAllBytes(ref.toNioPath())));
            documents.reloadFromDisk(document);Path index = Path.of(file.toNioPath() + ".crai");Files.delete(index);rejected(editor.queryLocus("chr1:10-12"));
            assertTrue(editor.statusText(), editor.statusText().contains("existing .crai"));assertFalse(Files.exists(index));assertEquals(2, editor.tracks().getRecordCount());
            assertTrue(editor.statusText(), editor.statusText().contains("Last completed reference: " + ref.toNioPath().toAbsolutePath().normalize()));
        } finally { Disposer.dispose(editor); }
    }
    public void testOtherGenomicFormatsDoNotOfferAReferenceSelector() throws Exception {
        var file = myFixture.getTempDirFixture().createFile("ordinary.fa", ">chr1\nACGT\n");var editor = new GenomeEditor(getProject(), file);
        try { assertNull(UIUtil.findComponentOfType(editor.getComponent(), TextFieldWithBrowseButton.class)); }
        finally { Disposer.dispose(editor); }
    }
    public void testChangingReferenceSelectionCancelsAnObsoleteRead() throws Exception { obsoleteRead(false); }
    public void testUnsavedReferenceChangesDuringReadCannotPublishLateTracks() throws Exception { obsoleteRead(true); }
    private void obsoleteRead(boolean editText) throws Exception {
        String property = "intellij.progress.task.ignoreHeadless",previous = System.getProperty(property);System.setProperty(property, "true");
        var release = new AtomicBoolean();var entered = new AtomicBoolean();var exited = new AtomicBoolean();
        VirtualFile file = source(editText ? "text-race.cram" : "selection-race.cram"),first = reference("first.fa", false),second = reference("second.fa", false);
        var editor = new GenomeEditor(getProject(), file, (path, region, ref, cancellation) -> {
            if (region.start() == 20) {
                entered.set(true);try { while (!release.get()) java.util.concurrent.locks.LockSupport.parkNanos(1_000_000); }finally { exited.set(true); }
            }
            return new GenomeResult(region, "controlled reference reader", List.of(new GenomeResult.Item("read", region.start() == 10 ? "initial" : "late", region.start(), region.end(), false, "literal")), List.of(), false, 4, 8);
        });
        try {
            selector(editor).setText(first.getPath());completed(editor.queryLocus("chr1:10-12"));var pending = editor.queryLocus("chr1:20-22");
            PlatformTestUtil.waitWithEventsDispatching("Controlled CRAM read entered", entered::get, 20);
            if (editText) {
                var document = FileDocumentManager.getInstance().getDocument(first);assertNotNull(document);
                WriteCommandAction.runWriteCommandAction(getProject(), () -> document.insertString(6, "A"));
            } else { selector(editor).setText(second.getPath());assertTrue(pending.isCompletedExceptionally()); }
            release.set(true);PlatformTestUtil.waitWithEventsDispatching("Obsolete CRAM backend exited", exited::get, 20);
            rejected(pending);PlatformTestUtil.dispatchAllEventsInIdeEventQueue();assertEquals("initial", editor.tracks().getSelectedName());assertEquals("chr1:10-12", editor.tracks().getLocusText());
            assertTrue(editor.statusText(), editor.statusText().contains("Last completed reference: " + first.toNioPath().toAbsolutePath().normalize()));
            if (editText) assertTrue(editor.statusText(), editor.statusText().contains("reference has unsaved Text changes"));
        } finally {
            release.set(true);Disposer.dispose(editor);if (previous == null) System.clearProperty(property);else System.setProperty(property, previous);
        }
    }
}
