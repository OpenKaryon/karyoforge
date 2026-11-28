package org.openkaryon.karyoforge.biology.genome;

import htsjdk.samtools.SAMSequenceRecord;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

public final class IndexedCramReferenceTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static SAMSequenceRecord sequence(int length) { return new SAMSequenceRecord("chr1", length); }
    private Path plain(String bases) throws Exception {
        Path path = temp.newFolder().toPath().resolve("reference with spaces.fa");Files.writeString(path, ">chr1\n" + bases + "\n");
        index(path, "chr1\t" + bases.length() + "\t6\t" + bases.length() + "\t" + (bases.length() + 1) + "\n");return path;
    }
    private void index(Path path, String text) throws Exception { Path index = Path.of(path + ".fai");Files.writeString(index, text);Files.setLastModifiedTime(index, Files.getLastModifiedTime(path)); }
    @Test public void referenceReadsRetainCompleteBasesBeyondThePreviewPrefix() throws Exception {
        String bases = "acgt".repeat(4096);Path path = plain(bases);byte[] before = Files.readAllBytes(path);
        try (var reference = new IndexedCramReference(path, () -> {})) {
            assertEquals(bases.toUpperCase(java.util.Locale.ROOT), new String(reference.getReferenceBases(sequence(bases.length()), false), java.nio.charset.StandardCharsets.US_ASCII));
            assertEquals(bases.substring(4090, 8196).toUpperCase(java.util.Locale.ROOT), new String(reference.getReferenceBasesByRegion(sequence(bases.length()), 4090, 4106), java.nio.charset.StandardCharsets.US_ASCII));
            assertTrue(reference.dataBytes() >= bases.length());assertTrue(reference.indexBytes() > 0);
        }
        assertArrayEquals(before, Files.readAllBytes(path));
    }
    @Test public void wrappedLineEndingsAreValidatedAndExcludedFromReturnedBases() throws Exception {
        for (String ending : new String[]{"\n", "\r\n", "\r"}) {
            Path path = temp.newFolder().toPath().resolve("wrapped.fa");Files.writeString(path, ">chr1" + ending + "acgt" + ending + "tgca" + ending);
            index(path, "chr1\t8\t" + (5 + ending.length()) + "\t4\t" + (4 + ending.length()) + "\n");
            try (var reference = new IndexedCramReference(path, () -> {})) { assertArrayEquals("CGTTGC".getBytes(), reference.getReferenceBasesByRegion(sequence(8), 1, 6)); }
        }
    }
    @Test public void realBgzfReferenceUsesOnlyItsExistingFaiAndGzi() throws Exception {
        Path path = temp.newFolder().toPath().resolve("reference.fa.bgz");
        for (String suffix : new String[]{"", ".fai", ".gzi"}) {
            try (var input = getClass().getResourceAsStream("/genome/cram/reference.fa.bgz" + suffix)) { Files.write(Path.of(path + suffix), java.util.Objects.requireNonNull(input).readAllBytes()); }
        }
        for (String suffix : new String[]{".fai", ".gzi"}) Files.setLastModifiedTime(Path.of(path + suffix), Files.getLastModifiedTime(path));
        byte[] before = Files.readAllBytes(path);
        try (var reference = new IndexedCramReference(path, () -> {})) { assertArrayEquals("CGTAC".getBytes(), reference.getReferenceBasesByRegion(sequence(1000), 9, 5));assertTrue(reference.dataBytes() > 0); }
        assertArrayEquals(before, Files.readAllBytes(path));Files.delete(Path.of(path + ".gzi"));
        assertThrows(IOException.class, () -> new IndexedCramReference(path, () -> {}));assertFalse(Files.exists(Path.of(path + ".gzi")));
    }
    @Test public void referenceSelectionRequiresAnExistingFreshBoundedFai() throws Exception {
        assertThrows(IOException.class, () -> new IndexedCramReference(null, () -> {}));Path path = plain("acgt");Path index = Path.of(path + ".fai");
        Files.setLastModifiedTime(index, FileTime.fromMillis(Files.getLastModifiedTime(path).toMillis() - 5000));assertThrows(IOException.class, () -> new IndexedCramReference(path, () -> {}));
        Files.delete(index);assertThrows(IOException.class, () -> new IndexedCramReference(path, () -> {}));assertFalse(Files.exists(index));
        try (var output = java.nio.channels.FileChannel.open(index, java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE)) { output.position(8L * 1024 * 1024);output.write(java.nio.ByteBuffer.wrap(new byte[]{0})); }
        assertThrows(IOException.class, () -> new IndexedCramReference(path, () -> {}));
    }
    @Test public void dictionaryBoundsAndMalformedGeometryCannotReturnFabricatedReference() throws Exception {
        Path path = plain("acgt");
        try (var reference = new IndexedCramReference(path, () -> {})) {
            assertThrows(UncheckedIOException.class, () -> reference.getReferenceBases(new SAMSequenceRecord("absent", 4), false));
            assertThrows(UncheckedIOException.class, () -> reference.getReferenceBases(sequence(5), false));
        }
        index(path, "chr1\t4\t9223372036854775807\t1\t3\n");
        try (var reference = new IndexedCramReference(path, () -> {})) { assertThrows(UncheckedIOException.class, () -> reference.getReferenceBasesByRegion(sequence(4), 2, 2)); }
    }
    @Test public void changedReferenceOrIndexIsRejectedDuringReadAndClose() throws Exception {
        for (boolean changeIndex : new boolean[]{false, true}) {
            Path path = plain("acgt"),changed = changeIndex ? Path.of(path + ".fai") : path;var reference = new IndexedCramReference(path, () -> {});
            Files.setLastModifiedTime(changed, FileTime.fromMillis(Files.getLastModifiedTime(changed).toMillis() + 5000));
            assertThrows(UncheckedIOException.class, () -> reference.getReferenceBases(sequence(4), false));assertThrows(IOException.class, reference::close);
        }
    }
    @Test public void cancelledAndClosedReferencesCannotBeReused() throws Exception {
        Path path = plain("acgt");var cancelled = new AtomicBoolean();Runnable check = () -> { if (cancelled.get()) throw new CancellationException(); };
        var reference = new IndexedCramReference(path, check);cancelled.set(true);assertThrows(CancellationException.class, () -> reference.getReferenceBases(sequence(4), false));
        assertThrows(CancellationException.class, reference::close);assertThrows(CancellationException.class, () -> new IndexedCramReference(path, check));
        cancelled.set(false);assertThrows(IllegalStateException.class, () -> reference.getReferenceBases(sequence(4), false));
    }
    @Test public void requestBoundsAreCheckedBeforeReadsAndContigEndsAreClamped() throws Exception {
        Path path = plain("acgt");
        try (var reference = new IndexedCramReference(path, () -> {})) {
            assertArrayEquals(new byte[0], reference.getReferenceBasesByRegion(sequence(4), 4, 0));
            assertArrayEquals("GT".getBytes(), reference.getReferenceBasesByRegion(sequence(4), 2, 10));
            assertThrows(IllegalArgumentException.class, () -> reference.getReferenceBasesByRegion(sequence(4), -1, 1));
            assertThrows(IllegalArgumentException.class, () -> reference.getReferenceBasesByRegion(sequence(4), 4, 1));
            assertThrows(IllegalArgumentException.class, () -> reference.getReferenceBasesByRegion(sequence(4), 0, IndexedCramReference.MAX_BASES + 1));
        }
    }
    @Test public void fullSixteenMiBReferenceWindowsRemainBoundedWithWrappedLines() throws Exception {
        Path path = temp.newFolder().toPath().resolve("bounded.fa");int bases = IndexedCramReference.MAX_BASES;
        byte[] block = "a\r\n".repeat(4096).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        try (var output = Files.newOutputStream(path)) { output.write(">chr1\n".getBytes());for (int n = 0; n < bases / 4096; n++) output.write(block); }
        index(path, "chr1\t" + bases + "\t6\t1\t3\n");
        try (var reference = new IndexedCramReference(path, () -> {})) {
            byte[] actual = reference.getReferenceBases(sequence(bases), false);assertEquals(bases, actual.length);
            assertEquals('A', actual[0]);assertEquals('A', actual[actual.length - 1]);assertEquals(3L * bases - 2, reference.dataBytes());
        }
    }
}
