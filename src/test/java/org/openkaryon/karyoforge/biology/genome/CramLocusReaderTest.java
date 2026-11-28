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

public final class CramLocusReaderTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private record Inputs(Path source, Path index, Path reference) {}
    @Test public void realCraiUsesOnlyTheExplicitPlainOrBgzfReferenceWithEitherIndexName() throws Exception {
        for (boolean compressed : List.of(false, true)) for (boolean alternate : List.of(false, true)) {
            var files = fixture("alignment.cram", compressed, alternate);byte[] source = Files.readAllBytes(files.source()),reference = Files.readAllBytes(files.reference());
            var result = query(files, "chr1:10-12");assertEquals(2, result.items().size());assertFalse(result.limited());
            assertEquals("read1", result.items().getFirst().name());assertEquals(10, result.items().getFirst().start());assertEquals(13, result.items().getFirst().end());
            assertEquals("CIGAR=4M; MAPQ=60; FLAGS=0; bases=CGTA", result.items().getFirst().detail());assertTrue(result.items().getLast().reverse());
            assertEquals("CRAI indexed overlap query; explicit local reference", result.access());assertTrue(result.dataBytes() > 0);assertTrue(result.indexBytes() > 0);
            assertArrayEquals(source, Files.readAllBytes(files.source()));assertArrayEquals(reference, Files.readAllBytes(files.reference()));assertEquals(0, GenomeProcess.activeChildren());
        }
        assertEquals(GenomeSourceKind.CRAM, GenomeSourceKind.detect("READS.CRAM"));assertNull(GenomeSourceKind.detect("reads.cram.gz"));
    }
    @Test public void actualBzip2AndLzmaBlocksDecodeInTheOwnedWorkerWithTheRecordLimit() throws Exception {
        for (String codec : List.of("bzip2", "lzma")) {
            var result = query(fixture("codec-" + codec + ".cram", false, false), "chr1:10-12");
            assertEquals(2000, result.items().size());assertTrue(result.limited());assertEquals("codec-read-00000", result.items().getFirst().name());
            assertEquals("codec-read-01999", result.items().getLast().name());assertTrue(result.items().getFirst().detail().startsWith("CIGAR=64M; MAPQ=60; FLAGS=0; bases=CGTACGTA"));
        }
    }
    @Test public void actualLegacyAndCurrentCramVersionsUseTheSameExplicitReferenceContract() throws Exception {
        for (String version : List.of("2-1", "3-1")) {
            var files = fixture("version-" + version + ".cram", false, false);var result = query(files, "chr1:10-12");
            assertEquals(2000, result.items().size());assertTrue(result.limited());assertEquals("codec-read-00000", result.items().getFirst().name());
            assertEquals("codec-read-01999", result.items().getLast().name());
        }
    }
    @Test public void missingReferenceOrReferenceIndexesStartNoHelperAndCreateNoFiles() throws Exception {
        var files = fixture("alignment.cram", false, false);
        assertTrue(assertThrows(IOException.class, () -> GenomeProcess.query(files.source(), GenomeRegion.parse("chr1:10-12"), null, () -> {})).getMessage().contains("explicitly"));
        Path fai = Path.of(files.reference() + ".fai");Files.delete(fai);assertThrows(IOException.class, () -> query(files, "chr1:10-12"));assertFalse(Files.exists(fai));
        var compressed = fixture("alignment.cram", true, false);Path gzi = Path.of(compressed.reference() + ".gzi");Files.delete(gzi);
        assertThrows(IOException.class, () -> query(compressed, "chr1:10-12"));assertFalse(Files.exists(gzi));assertEquals(0, GenomeProcess.activeChildren());
    }
    @Test public void staleOversizedOrMissingCraiNeverFallsBackOrRebuilds() throws Exception {
        var files = fixture("alignment.cram", false, true);Path preferred = Path.of(files.source() + ".crai");Files.write(preferred, resource("alignment.cram.crai"));
        Files.setLastModifiedTime(preferred, FileTime.fromMillis(Files.getLastModifiedTime(files.source()).toMillis() - 5000));
        assertTrue(assertThrows(IOException.class, () -> query(files, "chr1:10-12")).getMessage().contains("older"));
        try (var output = java.nio.channels.FileChannel.open(preferred, java.nio.file.StandardOpenOption.WRITE)) { output.position(64L * 1024 * 1024);output.write(java.nio.ByteBuffer.wrap(new byte[]{0})); }
        Files.setLastModifiedTime(preferred, Files.getLastModifiedTime(files.source()));assertTrue(assertThrows(IOException.class, () -> query(files, "chr1:10-12")).getMessage().contains("64 MiB"));
        Files.delete(preferred);assertEquals(2, query(files, "chr1:10-12").items().size());Files.delete(files.index());
        assertThrows(IOException.class, () -> query(files, "chr1:10-12"));assertFalse(Files.exists(preferred));assertFalse(Files.exists(files.index()));
    }
    @Test public void wrongReferenceMd5IsRejectedInsteadOfFetchingTheHeaderUri() throws Exception {
        var files = fixture("alignment.cram", false, false);String text = Files.readString(files.reference());
        Files.writeString(files.reference(), text.replace('C', 'A').replace('c', 'a').replace('G', 'A').replace('g', 'a').replace('T', 'A').replace('t', 'a'));
        Files.setLastModifiedTime(Path.of(files.reference() + ".fai"), Files.getLastModifiedTime(files.reference()));
        var failure = assertThrows(IOException.class, () -> query(files, "chr1:10-12"));assertTrue(failure.getMessage(), failure.getMessage().toLowerCase(java.util.Locale.ROOT).contains("md5"));assertEquals(0, GenomeProcess.activeChildren());
    }
    @Test public void emptyLociAndDictionaryBoundsRetainTheirAlignmentMeaning() throws Exception {
        var files = fixture("alignment.cram", false, false);assertTrue(query(files, "chr1:100-110").items().isEmpty());
        assertThrows(IOException.class, () -> query(files, "absent:1-10"));assertThrows(IOException.class, () -> query(files, "chr1:999-1001"));
    }
    @Test public void corruptCramAndCraiAreReportedByTheOwnedDecoder() throws Exception {
        var badIndex = fixture("alignment.cram", false, false);Files.writeString(badIndex.index(), "invalid CRAI");assertThrows(IOException.class, () -> query(badIndex, "chr1:10-12"));
        var badData = fixture("alignment.cram", false, false);byte[] bytes = Files.readAllBytes(badData.source());bytes[0] = 0;Files.write(badData.source(), bytes);
        Files.setLastModifiedTime(badData.index(), Files.getLastModifiedTime(badData.source()));assertThrows(IOException.class, () -> query(badData, "chr1:10-12"));assertEquals(0, GenomeProcess.activeChildren());
    }
    @Test public void changedSourceCraiReferenceFaiAndGziCannotPublishTheirResults() throws Exception {
        for (String changedKind : List.of("source", "crai", "reference", "fai", "gzi")) {
            var files = fixture("alignment.cram", true, false);Path changed = switch (changedKind) {
                case "source" -> files.source();case "crai" -> files.index();case "reference" -> files.reference();default -> Path.of(files.reference() + "." + changedKind);
            };var modified = new AtomicBoolean();
            assertThrows(IOException.class, () -> GenomeProcess.query(files.source(), GenomeRegion.parse("chr1:10-12"), files.reference(), () -> {
                if (GenomeProcess.activeChildren() > 0 && modified.compareAndSet(false, true)) {
                    try { Files.setLastModifiedTime(changed, FileTime.fromMillis(Files.getLastModifiedTime(changed).toMillis() + 5000)); }
                    catch (IOException failure) { throw new java.io.UncheckedIOException(failure); }
                }
            }));assertTrue(modified.get());assertEquals(0, GenomeProcess.activeChildren());
        }
    }
    @Test public void cancellationEndsTheOwnedCramChildWithoutChangingItsInputs() throws Exception {
        var files = fixture("codec-lzma.cram", false, false);byte[] source = Files.readAllBytes(files.source()),reference = Files.readAllBytes(files.reference());
        assertThrows(CancellationException.class, () -> GenomeProcess.query(files.source(), GenomeRegion.parse("chr1:10-12"), files.reference(), () -> {
            if (GenomeProcess.activeChildren() > 0) throw new CancellationException("Owned CRAM query cancelled");
        }));assertEquals(0, GenomeProcess.activeChildren());assertArrayEquals(source, Files.readAllBytes(files.source()));assertArrayEquals(reference, Files.readAllBytes(files.reference()));
    }
    private GenomeResult query(Inputs inputs, String locus) throws Exception { return GenomeProcess.query(inputs.source(), GenomeRegion.parse(locus), inputs.reference(), () -> {}); }
    private Inputs fixture(String name, boolean compressed, boolean alternate) throws Exception {
        Path root = temp.newFolder().toPath(),source = root.resolve("reads with spaces.CRAM"),index = alternate ? root.resolve("reads with spaces.crai") : Path.of(source + ".crai");
        Files.write(source, resource(name));Files.write(index, resource(name + ".crai"));Files.setLastModifiedTime(index, Files.getLastModifiedTime(source));
        String ref = compressed ? "reference.fa.bgz" : "reference.fa";Path reference = root.resolve(ref);Files.write(reference, resource(ref));
        for (String suffix : compressed ? List.of(".fai", ".gzi") : List.of(".fai")) { Files.write(Path.of(reference + suffix), resource(ref + suffix));Files.setLastModifiedTime(Path.of(reference + suffix), Files.getLastModifiedTime(reference)); }
        return new Inputs(source, index, reference);
    }
    static byte[] resource(String name) throws IOException {
        try (var input = CramLocusReaderTest.class.getResourceAsStream("/genome/cram/" + name)) { return java.util.Objects.requireNonNull(input).readAllBytes(); }
    }
}
