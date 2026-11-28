package org.openkaryon.karyoforge.biology.genome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

public final class BamLocusReaderTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    @Test public void realBaiAndCsiReturnActualSamtoolsSpansStrandAndDetailsWithEitherIndexName() throws Exception {
        for (String suffix : List.of(".bai", ".csi")) for (boolean alternate : List.of(false, true)) {
            Path source = fixture("alignment.bam", suffix, alternate);byte[] before = Files.readAllBytes(source);
            var result = query(source, "chr1:10-12");assertEquals(2, result.items().size());assertFalse(result.limited());
            var first = result.items().getFirst();assertEquals("read1", first.name());assertEquals(10, first.start());assertEquals(13, first.end());assertFalse(first.reverse());
            assertEquals("CIGAR=4M; MAPQ=60; FLAGS=0; bases=CGTA", first.detail());assertTrue(result.items().getLast().reverse());
            assertEquals("BAM index overlap query", result.access());assertTrue(result.dataBytes() > 0);assertTrue(result.indexBytes() > 0);
            assertArrayEquals(before, Files.readAllBytes(source));assertEquals(0, GenomeProcess.activeChildren());
        }
    }
    @Test public void noOverlapIsEmptyAndDictionaryBoundsAreRejected() throws Exception {
        Path source = fixture("alignment.bam", ".bai", false);
        assertTrue(query(source, "chr1:100-110").items().isEmpty());
        assertThrows(IOException.class, () -> query(source, "absent:1-10"));assertThrows(IOException.class, () -> query(source, "chr1:999-1001"));
    }
    @Test public void anAdditionalOverlapMarksTheTwoThousandRecordLimit() throws Exception {
        var result = query(fixture("many.bam", ".bai", false), "chr1:10-12");
        assertEquals(2000, result.items().size());assertTrue(result.limited());assertEquals("read1999", result.items().getLast().name());
    }
    @Test public void missingStaleAndOversizedPreferredIndexesNeverFallBackOrGenerate() throws Exception {
        Path source = fixture("alignment.bam", ".csi", false);Path preferred = Path.of(source + ".bai");
        Files.write(preferred, LocalHtsInputTest.resource("alignment.bam.bai"));Files.setLastModifiedTime(preferred, FileTime.fromMillis(Files.getLastModifiedTime(source).toMillis() - 5000));
        assertTrue(assertThrows(IOException.class, () -> query(source, "chr1:10-12")).getMessage().contains("older"));
        try (var output = java.nio.channels.FileChannel.open(preferred, java.nio.file.StandardOpenOption.WRITE)) { output.position(64L * 1024 * 1024);output.write(java.nio.ByteBuffer.wrap(new byte[]{0})); }
        Files.setLastModifiedTime(preferred, Files.getLastModifiedTime(source));assertTrue(assertThrows(IOException.class, () -> query(source, "chr1:10-12")).getMessage().contains("64 MiB"));
        Files.delete(preferred);Files.delete(Path.of(source + ".csi"));assertThrows(IOException.class, () -> query(source, "chr1:10-12"));assertFalse(Files.exists(preferred));
    }
    @Test public void malformedIndexAndCorruptBgzfCrcFailInsideTheOwnedWorker() throws Exception {
        Path badIndex = fixture("alignment.bam", ".bai", false);Path index = Path.of(badIndex + ".bai");Files.writeString(index, "invalid");
        assertThrows(IOException.class, () -> query(badIndex, "chr1:10-12"));
        Path crc = fixture("alignment.bam", ".bai", false);byte[] bytes = Files.readAllBytes(crc);int block = (bytes[16] & 255) + ((bytes[17] & 255) << 8) + 1;bytes[block - 8] ^= 1;
        Files.write(crc, bytes);Files.setLastModifiedTime(Path.of(crc + ".bai"), Files.getLastModifiedTime(crc));
        assertThrows(IOException.class, () -> query(crc, "chr1:10-12"));assertEquals(0, GenomeProcess.activeChildren());
    }
    @Test public void cancellationEndsTheOwnedDecoderWithoutChangingItsSource() throws Exception {
        Path source = fixture("many.bam", ".bai", false);byte[] before = Files.readAllBytes(source);
        assertThrows(CancellationException.class, () -> GenomeProcess.query(source, GenomeRegion.parse("chr1:10-12"), () -> { if (GenomeProcess.activeChildren() > 0) throw new CancellationException("Owned query cancelled"); }));
        assertArrayEquals(before, Files.readAllBytes(source));assertEquals(0, GenomeProcess.activeChildren());
    }
    @Test public void changedSourceAndIndexCannotPublishTheirResults() throws Exception {
        for (boolean changeIndex : List.of(false, true)) {
            Path source = fixture("alignment.bam", ".bai", false), changed = changeIndex ? Path.of(source + ".bai") : source;var modified = new AtomicBoolean();
            assertThrows(IOException.class, () -> GenomeProcess.query(source, GenomeRegion.parse("chr1:10-12"), () -> {
                if (GenomeProcess.activeChildren() > 0 && modified.compareAndSet(false, true)) {
                    try { Files.setLastModifiedTime(changed, FileTime.fromMillis(Files.getLastModifiedTime(changed).toMillis() + 5000)); }
                    catch (IOException error) { throw new java.io.UncheckedIOException(error); }
                }
            }));assertTrue(modified.get());assertEquals(0, GenomeProcess.activeChildren());
        }
    }
    @Test public void onlyTerminalBamNamesSelectTheAlignmentTransport() {
        assertEquals(GenomeSourceKind.BAM, GenomeSourceKind.detect("READS.BAM"));assertNull(GenomeSourceKind.detect("reads.bam.gz"));
        assertEquals(GenomeSourceKind.CRAM, GenomeSourceKind.detect("reads.cram"));assertNull(GenomeSourceKind.detect("reads.sam"));
    }
    private GenomeResult query(Path source, String locus) throws Exception { return GenomeProcess.query(source, GenomeRegion.parse(locus), () -> {}); }
    private Path fixture(String resource, String suffix, boolean alternate) throws Exception {
        Path source = temp.newFolder().toPath().resolve("reads with spaces.bam");Files.write(source, LocalHtsInputTest.resource(resource));
        Path index = alternate ? source.resolveSibling("reads with spaces" + suffix) : Path.of(source + suffix);
        Files.write(index, LocalHtsInputTest.resource(resource + suffix));Files.setLastModifiedTime(index, Files.getLastModifiedTime(source));return source;
    }
}
