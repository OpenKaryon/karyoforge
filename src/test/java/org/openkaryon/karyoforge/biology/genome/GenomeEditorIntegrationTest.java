package org.openkaryon.karyoforge.biology.genome;

import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.FileEditorManagerTestCase;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import org.openkaryon.karyoforge.data.preview.PreviewEditor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

public final class GenomeEditorIntegrationTest extends FileEditorManagerTestCase {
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
        var file = myFixture.getTempDirFixture().createFile(name, ">chr1\nacgtacgt\n");
        var index = Path.of(file.toNioPath() + ".fai");
        Files.writeString(index, "chr1\t8\t6\t8\t9\n");
        Files.setLastModifiedTime(index, Files.getLastModifiedTime(file.toNioPath()));
        return file;
    }
    private GenomeResult completed(CompletableFuture<GenomeResult> future) {
        PlatformTestUtil.waitWithEventsDispatching("Explicit locus query completes", future::isDone, 30);
        return future.join();
    }
    private void failed(CompletableFuture<GenomeResult> future) {
        PlatformTestUtil.waitWithEventsDispatching("Rejected locus query completes", future::isDone, 30);
        assertTrue(future.isCompletedExceptionally());
    }
    public void testRegisteredGenomePreservesPreviewTextAndQueriesThroughActualPluginClasspath() throws Exception {
        var file = source("registered.fa");
        var manager = FileEditorManager.getInstance(getProject());
        try {
            var editors = manager.openFile(file, true);
            assertTrue(Arrays.stream(editors).anyMatch(PreviewEditor.class::isInstance));
            assertTrue(Arrays.stream(editors).anyMatch(TextEditor.class::isInstance));
            var genome = Arrays.stream(editors).filter(GenomeEditor.class::isInstance).map(GenomeEditor.class::cast).findFirst().orElseThrow();
            assertFalse(genome.isQuerying()); assertEquals(0, genome.tracks().getRecordCount());
            assertEquals(0, GenomeProcess.activeChildren());
            assertFalse(manager.getSelectedEditor(file) instanceof GenomeEditor);
            manager.setSelectedEditor(file, GenomeEditorProvider.ID);
            assertFalse(genome.isQuerying());
            var result = completed(genome.queryLocus("chr1:2-5"));
            assertEquals("CGTA", result.items().getFirst().detail());
            assertEquals("chr1:2-5", genome.tracks().getLocusText());
            assertEquals("chr1", genome.tracks().getSelectedName());
            assertEquals(">chr1\nacgtacgt\n", Files.readString(file.toNioPath()));
            assertEquals(0, GenomeProcess.activeChildren());
        } finally { manager.closeFile(file); }
    }
    public void testOpeningUnindexedSourceCreatesNoDocumentOrHelperAndNeverBuildsAnIndex() throws Exception {
        var file = myFixture.getTempDirFixture().createFile("unindexed.fa", ">chr1\nACGT\n");
        var editor = new GenomeEditor(getProject(), file);
        try {
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
            assertEquals(0, editor.getDocuments().length);
            assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(editor));
            editor.selectNotify(); assertEquals(0, GenomeProcess.activeChildren());
            failed(editor.queryLocus("chr1:1-4"));
            assertTrue(editor.statusText(), editor.statusText().contains("existing .fai"));
            assertFalse(Files.exists(Path.of(file.toNioPath() + ".fai")));
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
            assertEquals(0, GenomeProcess.activeChildren());
            var compressed = myFixture.getTempDirFixture().createFile("compressed.fa.gz", "");
            assertTrue(new GenomeEditorProvider().accept(getProject(), compressed));
        } finally { Disposer.dispose(editor); }
    }
    public void testStaleIndexAndUnsavedTextKeepLastCompletedTrack() throws Exception {
        var file = source("changed.fa"); var editor = new GenomeEditor(getProject(), file);
        try {
            completed(editor.queryLocus("chr1:1-4"));
            var index = Path.of(file.toNioPath() + ".fai");
            Files.setLastModifiedTime(index, FileTime.fromMillis(Files.getLastModifiedTime(file.toNioPath()).toMillis() - 10_000));
            failed(editor.queryLocus("chr1:5-8"));
            assertTrue(editor.statusText(), editor.statusText().contains("older than"));
            assertEquals("chr1:1-4", editor.tracks().getLocusText());
            var document = FileDocumentManager.getInstance().getDocument(file); assertNotNull(document);
            WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText(">chr1\nTTTTTTTT\n"));
            failed(editor.queryLocus("chr1:1-4"));
            assertTrue(editor.statusText(), editor.statusText().contains("Save the Text editor"));
            assertEquals(">chr1\nacgtacgt\n", Files.readString(file.toNioPath()));
            assertEquals("ACGT", editor.tracks().snapshot().items().getFirst().detail());
            FileDocumentManager.getInstance().saveDocument(document);
        } finally { Disposer.dispose(editor); }
    }
    public void testReplacedStoppedAndDisposedTasksCannotPublishLateTracks() throws Exception {
        String key = "intellij.progress.task.ignoreHeadless", previous = System.getProperty(key);
        System.setProperty(key, "true");
        var release = new AtomicBoolean(); var entered = new AtomicBoolean(); var exited = new AtomicBoolean();
        var file = source("lifecycle.fa");
        var editor = new GenomeEditor(getProject(), file, (path, region, cancellation) -> {
            if (region.start() == 1) {
                entered.set(true);
                try { while (!release.get()) java.util.concurrent.locks.LockSupport.parkNanos(1_000_000); }
                finally { exited.set(true); }
            }
            return new GenomeResult(region, "controlled local reader", java.util.List.of(
                    new GenomeResult.Item("reference", "chr1", region.start(), region.end(), false, "literal")), java.util.List.of(), false, 4, 16);
        });
        try {
            var obsolete = editor.queryLocus("chr1:1-4");
            PlatformTestUtil.waitWithEventsDispatching("Controlled old query entered", entered::get, 20);
            completed(editor.queryLocus("chr1:5-8"));
            assertTrue(obsolete.isCompletedExceptionally());
            release.set(true);
            PlatformTestUtil.waitWithEventsDispatching("Obsolete backend exited", exited::get, 20);
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            assertEquals("chr1:5-8", editor.tracks().getLocusText());
            release.set(false); entered.set(false); exited.set(false);
            var stopped = editor.queryLocus("chr1:1-4");
            PlatformTestUtil.waitWithEventsDispatching("Controlled stopped query entered", entered::get, 20);
            editor.stop(); assertTrue(stopped.isCompletedExceptionally()); assertFalse(editor.isQuerying());
            release.set(true);
            PlatformTestUtil.waitWithEventsDispatching("Stopped backend exited", exited::get, 20);
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            assertEquals("chr1:5-8", editor.tracks().getLocusText());
            release.set(false); entered.set(false); exited.set(false);
            var disposed = editor.queryLocus("chr1:1-4");
            PlatformTestUtil.waitWithEventsDispatching("Controlled disposed query entered", entered::get, 20);
            Disposer.dispose(editor); release.set(true);
            PlatformTestUtil.waitWithEventsDispatching("Disposed backend exited", exited::get, 20);
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            assertTrue(disposed.isCompletedExceptionally()); assertFalse(editor.isValid());
            assertEquals(0, editor.tracks().getRecordCount());
        } finally {
            release.set(true); if (editor.isValid()) Disposer.dispose(editor);
            if (previous == null) System.clearProperty(key); else System.setProperty(key, previous);
        }
    }
    public void testRegisteredBgzfGenomeSharesPreviewWithoutCreatingADocument() throws Exception {
        var file = myFixture.getTempDirFixture().createFile("indexed.fa.bgz", "");
        byte[] source = BgzfFastaLocusReaderTest.block(">chr1\nacgtacgt\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        com.intellij.openapi.application.WriteAction.run(() -> file.setBinaryContent(source));
        var stamp = Files.getLastModifiedTime(file.toNioPath());
        var index = Path.of(file.toNioPath() + ".fai"); var gzi = Path.of(file.toNioPath() + ".gzi");
        Files.writeString(index, "chr1\t8\t6\t8\t9\n"); Files.setLastModifiedTime(index, stamp);
        Files.write(gzi, new byte[8]); Files.setLastModifiedTime(gzi, stamp);
        var manager = FileEditorManager.getInstance(getProject());
        try {
            var editors = manager.openFile(file, true);
            assertTrue(Arrays.stream(editors).anyMatch(PreviewEditor.class::isInstance));
            var genome = Arrays.stream(editors).filter(GenomeEditor.class::isInstance).map(GenomeEditor.class::cast).findFirst().orElseThrow();
            assertEquals(0, genome.tracks().getRecordCount()); assertFalse(genome.isQuerying());
            manager.setSelectedEditor(file, GenomeEditorProvider.ID);
            var result = completed(genome.queryLocus("chr1:2-5"));
            assertEquals("CGTA", result.items().getFirst().detail()); assertTrue(result.access().contains("FAI/GZI"));
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
            assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(genome));
            Files.delete(gzi); failed(genome.queryLocus("chr1:5-8"));
            assertTrue(genome.statusText(), genome.statusText().contains("existing .gzi"));
            assertEquals("chr1:2-5", genome.tracks().getLocusText());
            assertTrue(Arrays.equals(source, Files.readAllBytes(file.toNioPath())));
            assertFalse(Files.exists(gzi));
        } finally { manager.closeFile(file); }
    }
    public void testOrdinaryGzipGenomeRejectsMissingGziAndAvoidsSequentialFallback() throws Exception {
        var file = myFixture.getTempDirFixture().createFile("ordinary.fa.gz", "");
        var buffer = new java.io.ByteArrayOutputStream();
        try (var gzip = new java.util.zip.GZIPOutputStream(buffer)) { gzip.write(">chr1\nacgt\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII)); }
        byte[] source = buffer.toByteArray(); com.intellij.openapi.application.WriteAction.run(() -> file.setBinaryContent(source));
        var stamp = Files.getLastModifiedTime(file.toNioPath()); var fai = Path.of(file.toNioPath() + ".fai");
        Files.writeString(fai, "chr1\t4\t6\t4\t5\n"); Files.setLastModifiedTime(fai, stamp);
        var editor = new GenomeEditor(getProject(), file);
        try {
            failed(editor.queryLocus("chr1:1-4")); assertTrue(editor.statusText().contains("existing .gzi"));
            var gzi = Path.of(file.toNioPath() + ".gzi"); Files.write(gzi, new byte[8]); Files.setLastModifiedTime(gzi, stamp);
            failed(editor.queryLocus("chr1:1-4")); assertTrue(editor.statusText(), editor.statusText().contains("BGZF"));
            assertEquals(0, editor.tracks().getRecordCount()); assertEquals(0, GenomeProcess.activeChildren());
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
            assertTrue(Arrays.equals(source, Files.readAllBytes(file.toNioPath())));
        } finally { Disposer.dispose(editor); }
    }
    private VirtualFile indexedText(String name, String kind) throws Exception {
        var file = myFixture.getTempDirFixture().createFile(name, "");
        byte[] source;
        try (var input = getClass().getResourceAsStream("/genome/tabix/" + name)) { assertNotNull(input); source = input.readAllBytes(); }
        com.intellij.openapi.application.WriteAction.run(() -> file.setBinaryContent(source));
        byte[] index;
        try (var input = getClass().getResourceAsStream("/genome/tabix/" + name + "." + kind)) { assertNotNull(input); index = input.readAllBytes(); }
        var target = Path.of(file.toNioPath() + "." + kind); Files.write(target, index);
        Files.setLastModifiedTime(target, Files.getLastModifiedTime(file.toNioPath())); return file;
    }
    public void testRealTabixFormatsShareNativePreviewsAndQueryTheCorrectIndexSet() throws Exception {
        var manager = FileEditorManager.getInstance(getProject());
        for (String family : java.util.List.of("variants.vcf", "intervals.bed", "annotations.gff3", "annotations.gtf")) {
            int dot = family.indexOf('.');
            for (String kind : java.util.List.of("tbi", "csi")) {
                String name = family.substring(0, dot) + "-" + kind + family.substring(dot) + ".bgz";
                var file = indexedText(name, kind); byte[] saved = Files.readAllBytes(file.toNioPath());
                try {
                    var editors = manager.openFile(file, true);
                    assertTrue(Arrays.stream(editors).anyMatch(PreviewEditor.class::isInstance));
                    var genome = Arrays.stream(editors).filter(GenomeEditor.class::isInstance).map(GenomeEditor.class::cast).findFirst().orElseThrow();
                    assertFalse(genome.isQuerying()); assertEquals(0, genome.tracks().getRecordCount());
                    manager.setSelectedEditor(file, GenomeEditorProvider.ID);
                    var result = completed(genome.queryLocus("chr1:10-12"));
                    String expected;
                    try (var input = getClass().getResourceAsStream("/genome/tabix/" + name + ".expected.txt")) { assertNotNull(input); expected = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); }
                    assertEquals(expected.lines().toList(), result.items().stream().map(GenomeResult.Item::detail).toList());
                    assertTrue(result.access(), result.access().contains(kind.toUpperCase(java.util.Locale.ROOT)));
                    assertEquals(result.items().size(), genome.tracks().getRecordCount());
                    assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
                    assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(genome));
                    assertFalse(Files.exists(Path.of(file.toNioPath() + ".fai")));
                    assertFalse(Files.exists(Path.of(file.toNioPath() + ".gzi")));
                    assertTrue(Arrays.equals(saved, Files.readAllBytes(file.toNioPath())));
                } finally { manager.closeFile(file); }
            }
        }
    }
    public void testDeletedTabixIndexRetainsTheLastCompletedTrackWithoutReplacingIt() throws Exception {
        var file = indexedText("intervals-tbi.bed.bgz", "tbi"); var genome = new GenomeEditor(getProject(), file);
        try {
            var initial = completed(genome.queryLocus("chr1:10-12")); assertEquals(2, initial.items().size());
            var index = Path.of(file.toNioPath() + ".tbi"); Files.delete(index);
            failed(genome.queryLocus("chr1:11-12")); assertTrue(genome.statusText(), genome.statusText().contains("existing .tbi"));
            assertEquals("chr1:10-12", genome.tracks().getLocusText()); assertEquals(2, genome.tracks().getRecordCount());
            assertFalse(Files.exists(index)); assertFalse(Files.exists(Path.of(file.toNioPath() + ".csi")));
            var plain = myFixture.getTempDirFixture().createFile("plain.vcf", "");
            assertFalse(new GenomeEditorProvider().accept(getProject(), plain));
        } finally { Disposer.dispose(genome); }
    }
    private VirtualFile indexedBam(String name, String kind, boolean alternate) throws Exception {
        var file = myFixture.getTempDirFixture().createFile(name, "");
        byte[] bytes = LocalHtsInputTest.resource("alignment.bam");
        com.intellij.openapi.application.WriteAction.run(() -> file.setBinaryContent(bytes));
        Path index = alternate ? file.toNioPath().resolveSibling(name.replaceFirst("\\.[^.]+$", "") + "." + kind) : Path.of(file.toNioPath() + "." + kind);
        Files.write(index, LocalHtsInputTest.resource("alignment.bam." + kind));Files.setLastModifiedTime(index, Files.getLastModifiedTime(file.toNioPath()));return file;
    }
    public void testActualBamQueriesUseOnlyTheOwnedVendorRuntimeAndCreateNoSourceDocuments() throws Exception {
        var manager = FileEditorManager.getInstance(getProject());
        for (String kind : java.util.List.of("bai", "csi")) {
            var file = indexedBam("reads-" + kind + ".bam", kind, kind.equals("csi"));byte[] before = Files.readAllBytes(file.toNioPath());
            try {
                var editors = manager.openFile(file, true);
                var genome = Arrays.stream(editors).filter(GenomeEditor.class::isInstance).map(GenomeEditor.class::cast).findFirst().orElseThrow();
                assertTrue(manager.getSelectedEditor(file) instanceof GenomeEditor);
                assertFalse(genome.isQuerying());assertEquals(0, GenomeProcess.activeChildren());assertEquals(0, genome.tracks().getRecordCount());
                assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
                var result = completed(genome.queryLocus("chr1:10-12"));assertEquals(2, result.items().size());assertEquals("BAM index overlap query", result.access());
                assertEquals("read1", genome.tracks().getSelectedName());assertFalse(result.items().getFirst().reverse());assertTrue(result.items().getLast().reverse());
                assertEquals("CIGAR=4M; MAPQ=60; FLAGS=0; bases=CGTA", result.items().getFirst().detail());
                assertNull(FileDocumentManager.getInstance().getCachedDocument(file));assertEquals(0, genome.getDocuments().length);
                assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(genome));assertTrue(Arrays.equals(before, Files.readAllBytes(file.toNioPath())));
                assertFalse(Files.exists(Path.of(file.toNioPath() + ".fai")));assertEquals(0, GenomeProcess.activeChildren());
            } finally { manager.closeFile(file); }
        }
    }
    public void testMissingBamIndexRetainsTheLastTrackWithoutCreatingAnotherIndex() throws Exception {
        var file = indexedBam("missing-index.bam", "bai", false);var genome = new GenomeEditor(getProject(), file);
        try {
            assertEquals(2, completed(genome.queryLocus("chr1:10-12")).items().size());Path index = Path.of(file.toNioPath() + ".bai");Files.delete(index);
            failed(genome.queryLocus("chr1:11-12"));assertTrue(genome.statusText(), genome.statusText().contains("existing .bai or .csi BAM"));
            assertEquals("chr1:10-12", genome.tracks().getLocusText());assertEquals(2, genome.tracks().getRecordCount());
            assertFalse(Files.exists(index));assertFalse(Files.exists(Path.of(file.toNioPath() + ".csi")));
        } finally { Disposer.dispose(genome); }
    }
}
