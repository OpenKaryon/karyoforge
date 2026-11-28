package org.openkaryon.karyoforge.biology.genome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public final class FastaLocusReaderTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    private Path fasta(String sequence, int line, String ending) throws Exception {
        var path = files.newFile("reference-" + System.nanoTime() + ".fa").toPath();
        var text = new StringBuilder(">chr1 description" + ending);
        int offset = text.toString().getBytes(StandardCharsets.UTF_8).length;
        for (int start = 0; start < sequence.length(); start += line) text.append(sequence, start, Math.min(sequence.length(), start + line)).append(ending);
        Files.writeString(path, text);
        index(path, "chr1\t" + sequence.length() + "\t" + offset + "\t" + line + "\t" + (line + ending.length()) + "\n");
        return path;
    }
    private void index(Path path, String text) throws Exception {
        var index = Path.of(path + ".fai"); Files.writeString(index, text);
        Files.setLastModifiedTime(index, Files.getLastModifiedTime(path));
    }
    private GenomeResult query(Path path, String locus) throws IOException { return new FastaLocusReader().query(path, GenomeRegion.parse(locus), () -> {}); }

    @Test public void wrappedLfCrAndCrLfQueriesUseInclusiveCoordinatesAndUppercaseReference() throws Exception {
        for (String ending : new String[]{"\n", "\r", "\r\n"}) {
            var path = fasta("acgtN?-*ACGT", 4, ending); byte[] original = Files.readAllBytes(path);
            var result = query(path, "chr1:3-10");
            assertEquals("GTN?-*AC", result.items().getFirst().detail());
            assertEquals(3, result.items().getFirst().start()); assertEquals(10, result.items().getFirst().end());
            assertEquals(8 + 2L * ending.length(), result.dataBytes());
            assertEquals(Files.size(Path.of(path + ".fai")), result.indexBytes());
            assertArrayEquals(original, Files.readAllBytes(path));
        }
    }
    @Test public void aFarIndexedWindowDoesNotScanItsInvalidSparsePrefix() throws Exception {
        var path = files.newFile("far.fa").toPath(); long offset = 256L * 1024 * 1024;
        try (var out = new RandomAccessFile(path.toFile(), "rw")) { out.write(0xff); out.seek(offset); out.write("acgtACGT\n".getBytes(StandardCharsets.US_ASCII)); }
        index(path, "chr1\t8\t" + offset + "\t8\t9\n");
        var result = query(path, "chr1:1-4");
        assertEquals("ACGT", result.items().getFirst().detail()); assertEquals(4, result.dataBytes());
        assertTrue(Files.size(path) > 256L * 1024 * 1024);
    }
    @Test public void missingAndStaleIndexesDoNotTriggerCreationOrFallbackScanning() throws Exception {
        var path = files.newFile("missing.fa").toPath(); Files.writeString(path, ">chr1\nACGT\n");
        assertThrows(IOException.class, () -> query(path, "chr1:1-4")); assertFalse(Files.exists(Path.of(path + ".fai")));
        index(path, "chr1\t4\t6\t4\t5\n");
        Files.setLastModifiedTime(Path.of(path + ".fai"), FileTime.fromMillis(Files.getLastModifiedTime(path).toMillis() - 1000));
        assertTrue(assertThrows(IOException.class, () -> query(path, "chr1:1-4")).getMessage().contains("older"));
    }
    @Test public void malformedGeometryDuplicateContigsAndOffsetOverflowAreRejected() throws Exception {
        var path = fasta("ACGTACGT", 4, "\n");
        for (String row : new String[]{"chr1\t8\t18\t0\t5\n", "chr1\t8\t18\t4\t3\n", "chr1\t8\t18\t4\t7\n", "chr1\t-1\t18\t4\t5\n", "chr1\t8\t9223372036854775807\t4\t5\n", "chr1\t8\t18\t4\t5\nchr1\t8\t18\t4\t5\n"}) {
            index(path, row); assertThrows(IOException.class, () -> query(path, "chr1:2-4"));
        }
    }
    @Test public void outsideLociTruncatedDataAndWrongLineEndingsAreRejected() throws Exception {
        var path = fasta("ACGTACGT", 4, "\n");
        assertThrows(IOException.class, () -> query(path, "absent:1-2")); assertThrows(IOException.class, () -> query(path, "chr1:1-9"));
        index(path, "chr1\t8\t18\t4\t6\n"); assertThrows(IOException.class, () -> query(path, "chr1:1-8"));
        index(path, "chr1\t100\t18\t4\t5\n"); assertThrows(IOException.class, () -> query(path, "chr1:80-100"));
    }
    @Test public void indexRowsAndTotalIndexSizeAreBoundedBeforeParsing() throws Exception {
        var path = fasta("ACGT", 4, "\n");
        index(path, "x".repeat(4097)); assertThrows(IOException.class, () -> query(path, "chr1:1-4"));
        var selected = Path.of(path + ".fai");
        try (var out = new RandomAccessFile(selected.toFile(), "rw")) { out.setLength(8L * 1024 * 1024 + 1); }
        Files.setLastModifiedTime(selected, Files.getLastModifiedTime(path));
        assertTrue(assertThrows(IOException.class, () -> query(path, "chr1:1-4")).getMessage().contains("8 MiB"));
    }
    @Test public void cancellationAndSourceChangesNeverReturnAPartialResult() throws Exception {
        var path = fasta("ACGT".repeat(10000), 40, "\n"); var calls = new AtomicInteger();
        assertThrows(CancellationException.class, () -> new FastaLocusReader().query(path, new GenomeRegion("chr1", 1, 1000), () -> { if (calls.incrementAndGet() > 4) throw new CancellationException(); }));
        calls.set(0);
        assertThrows(IOException.class, () -> new FastaLocusReader().query(path, new GenomeRegion("chr1", 1, 1000), () -> {
            if (calls.incrementAndGet() == 4) try { Files.setLastModifiedTime(path, FileTime.fromMillis(Files.getLastModifiedTime(path).toMillis() + 1000)); } catch (IOException failure) { throw new java.io.UncheckedIOException(failure); }
        }));
        Files.delete(path); Files.delete(Path.of(path + ".fai"));
    }
    @Test public void maximumSpanAcrossOneBaseLinesKeepsOnlyABoundedDetailPrefix() throws Exception {
        var path = fasta("acgt".repeat(250000), 1, "\n"); var result = query(path, "chr1:1-1000000");
        assertEquals(4096, result.items().getFirst().detail().length()); assertEquals("ACGT".repeat(1024), result.items().getFirst().detail());
        assertEquals(1_999_999, result.dataBytes()); assertFalse(result.limited());
    }
    @Test public void regionParsingZoomAndBoundsRemainDeterministic() {
        assertEquals(new GenomeRegion("chr1", 1000, 2000), GenomeRegion.parse("chr1:1,000-2,000"));
        assertEquals(new GenomeRegion("chr1", 1, 2000), new GenomeRegion("chr1", 1, 1000).zoom(2));
        var edge = new GenomeRegion("chr1", Integer.MAX_VALUE - 100, Integer.MAX_VALUE).zoom(2);
        assertEquals(Integer.MAX_VALUE, edge.end()); assertEquals(202, edge.length());
        for (String bad : new String[]{"chr1:0-1", "chr1:4-1", "chr1:1-1000001", "chr 1:1-4", "chr1:1-2147483648"}) assertThrows(IllegalArgumentException.class, () -> GenomeRegion.parse(bad));
        assertThrows(IllegalArgumentException.class, () -> new GenomeRegion("chr1", 1, 4).zoom(Double.NaN));
    }
}
