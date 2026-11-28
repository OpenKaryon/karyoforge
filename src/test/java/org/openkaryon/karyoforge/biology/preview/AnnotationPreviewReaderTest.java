package org.openkaryon.karyoforge.biology.preview;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public final class AnnotationPreviewReaderTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    private static final String FEATURE = "chr1\tsource\tgene\t1\t9\t.\t+\t.\tID=gene1;Name=literal%20name";
    private Path file(String name, String text) throws IOException { return Files.writeString(files.newFile(name).toPath(), text); }
    private AnnotationPreviewReader reader(AnnotationPreviewReader.Format format) { return new AnnotationPreviewReader(format); }

    @Test public void gffKeepsLiteralFieldsCommentsOffsetsAndSourceBytes() throws Exception {
        String prefix = "\ufeff##gff-version 3\r\n# retained β header\r\n";
        var path = file("features.gff3", prefix + FEATURE + "\r\n");
        byte[] before = Files.readAllBytes(path);
        var page = reader(AnnotationPreviewReader.Format.GFF).read(path, null, () -> {});
        assertEquals(1, page.rows().size());
        assertEquals(prefix.getBytes(StandardCharsets.UTF_8).length, page.rows().getFirst().offset());
        assertEquals("1", page.rows().getFirst().values().get(3));
        assertEquals("9", page.rows().getFirst().values().get(4));
        assertEquals("ID=gene1;Name=literal%20name", page.rows().getFirst().values().get(8));
        assertEquals(List.of("##gff-version 3", "# retained β header"), page.header().metadata());
        assertTrue(page.rows().getFirst().warnings().isEmpty());
        assertArrayEquals(before, Files.readAllBytes(path));
    }

    @Test public void embeddedFastaEndsFeaturesBeforeEvenInvalidSequenceBytes() throws Exception {
        var path = files.newFile("embedded.gff").toPath();
        byte[] text = (FEATURE + "\n##FASTA\n").getBytes(StandardCharsets.UTF_8);
        byte[] source = java.util.Arrays.copyOf(text, text.length + 2);
        source[text.length] = 0; source[text.length + 1] = (byte) 0xff;
        Files.write(path, source);
        var page = reader(AnnotationPreviewReader.Format.GFF).read(path, null, () -> {});
        assertEquals(1, page.rows().size());
        assertNull(page.next());
        assertEquals(text.length, page.scannedBytes());
        assertTrue(page.warnings().toString().contains("Embedded GFF FASTA"));
        assertArrayEquals(source, Files.readAllBytes(path));
    }

    @Test public void gtfPreservesQuotedAttributesAndTreatsFastaDirectiveAsMetadata() throws Exception {
        String attributes = "gene_id \"g1\"; transcript_id \"t1\"; note \"a=b; c\";";
        var path = file("features.gtf", "##FASTA\nchr2\tsource\texon\t0004\t12\t.\t-\t0\t" + attributes + "\n");
        var page = reader(AnnotationPreviewReader.Format.GTF).read(path, null, () -> {});
        assertEquals("0004", page.rows().getFirst().values().get(3));
        assertEquals(attributes, page.rows().getFirst().values().get(8));
        assertTrue(page.warnings().isEmpty());
        assertEquals(List.of("##FASTA"), page.header().metadata());
    }

    @Test public void bedRetainsZeroBasedExclusiveIntervalsOptionalColumnsAndDirectives() throws Exception {
        String prefix = "track name=\"literal β intervals\"\nbrowser position chr1:1-9\n# source comment\n\n";
        String record = "chr1\t0\t9\tinterval\t42\t+\t1\t8\t1,2,3\t2\t4,5\t0,4\n";
        var path = file("intervals.bed", prefix + record);
        var page = reader(AnnotationPreviewReader.Format.BED).read(path, null, () -> {});
        var row = page.rows().getFirst();
        assertEquals(prefix.getBytes(StandardCharsets.UTF_8).length, row.offset());
        assertEquals("0", row.values().get(1)); assertEquals("9", row.values().get(2));
        assertEquals("blockCount", page.columns().get(9));
        assertEquals("blockStarts", page.columns().get(11));
        assertEquals(3, page.header().metadata().size());
        assertTrue(row.warnings().isEmpty());
    }

    @Test public void directivePrefixesDoNotHideAContigNamedTrack2() throws Exception {
        var page = reader(AnnotationPreviewReader.Format.BED).read(file("prefix.bed", "track2 0 9\n"), null, () -> {});
        assertEquals("track2", page.rows().getFirst().values().getFirst());
        assertTrue(page.header().metadata().isEmpty());
    }

    @Test public void malformedShapesAndIntervalsProduceWarningsWithoutChangingValues() throws Exception {
        var gff = reader(AnnotationPreviewReader.Format.GFF).read(file("invalid.gff", "chr1\ts\tgene\t0\t-1\t.\t+\t.\tx\textra\n"), null, () -> {});
        assertEquals("0", gff.rows().getFirst().values().get(3));
        assertTrue(gff.rows().getFirst().warnings().toString().contains("9 tab-separated"));
        assertTrue(gff.rows().getFirst().warnings().toString().contains("Invalid coordinate"));
        var bed = reader(AnnotationPreviewReader.Format.BED).read(file("invalid.bed", "chr1 nope 3\nchr1 2\n"), null, () -> {});
        assertTrue(bed.rows().getFirst().warnings().toString().contains("not integers"));
        assertTrue(bed.rows().get(1).warnings().toString().contains("at least 3"));
    }

    @Test public void longUnicodeFieldsAreClippedOnCharacterBoundariesAndFullyConsumed() throws Exception {
        String value = "λ".repeat(5000);
        var path = file("long.gff", "chr1\ts\tgene\t1\t2\t.\t+\t.\t" + value + "\n" + FEATURE + "\n");
        var page = reader(AnnotationPreviewReader.Format.GFF).read(path, null, () -> {});
        assertEquals("λ".repeat(2048), page.rows().getFirst().values().get(8));
        assertTrue(page.rows().getFirst().warnings().toString().contains("clipped"));
        assertEquals("ID=gene1;Name=literal%20name", page.rows().get(1).values().get(8));
        assertEquals(Files.size(path), page.scannedBytes());
    }

    @Test public void oversizedBedLinesAndExtraColumnsRemainBounded() throws Exception {
        var bed = reader(AnnotationPreviewReader.Format.BED).read(file("long.bed", "chr1 0 9 " + "x".repeat(80_000) + "\n"), null, () -> {});
        assertEquals(4096, bed.rows().getFirst().values().get(3).length());
        assertTrue(bed.rows().getFirst().warnings().toString().contains("Long BED row"));
        var gff = reader(AnnotationPreviewReader.Format.GFF).read(file("wide.gff", String.join("\t", java.util.Collections.nCopies(300, ".")) + "\n"), null, () -> {});
        assertEquals(256, gff.rows().getFirst().values().size());
        assertEquals(256, gff.columns().size());
        assertTrue(gff.rows().getFirst().warnings().toString().contains("beyond 256"));
    }

    @Test public void metadataAndPreviousPagesHaveStableBoundedSnapshots() throws Exception {
        var path = file("pages.gff", "# initial\n" + (FEATURE + "\n").repeat(200) + "# later\n" + FEATURE + "\n");
        var reader = reader(AnnotationPreviewReader.Format.GFF);
        var first = reader.read(path, null, () -> {});
        assertEquals(200, first.rows().size());
        var next = reader.read(path, first.next(), () -> {});
        assertEquals(201, next.rows().getFirst().number());
        assertEquals(List.of("# initial", "# later"), next.header().metadata());
        var previous = reader.read(path, first.start(), () -> {});
        assertEquals(first.header(), previous.header());
        assertEquals(first.rows(), previous.rows());
        var many = reader.read(file("headers.gff", ("#" + "x".repeat(300) + "\n").repeat(300) + FEATURE + "\n"), null, () -> {});
        assertTrue(many.header().metadata().size() <= 256);
        assertTrue(many.header().metadata().stream().mapToInt(String::length).sum() <= 64 * 1024);
        assertTrue(many.warnings().toString().contains("Additional metadata"));
    }

    @Test public void pageTextBudgetHasAVisibleWarningAndAnExactContinuation() throws Exception {
        String row = "chr1 0 9 " + String.join(" ", java.util.Collections.nCopies(9, "x".repeat(4096))) + "\n";
        var path = file("page-budget.bed", row.repeat(30));
        var reader = reader(AnnotationPreviewReader.Format.BED);
        var first = reader.read(path, null, () -> {});
        assertTrue(first.rows().size() < 30);
        assertNotNull(first.next());
        assertTrue(first.warnings().toString().contains("preview text budget"));
        var next = reader.read(path, first.next(), () -> {});
        assertEquals(first.rows().size() + 1L, next.rows().getFirst().number());
        assertEquals(first.scannedBytes(), next.rows().getFirst().offset());
        assertEquals(30, first.rows().size() + next.rows().size());
    }

    @Test public void invalidBytesBeyondTheDisplayedFieldStillFailValidation() throws Exception {
        var path = files.newFile("invalid-bytes.gff").toPath();
        byte[] valid = ("chr1\ts\tgene\t1\t2\t.\t+\t.\t" + "x".repeat(5000)).getBytes(StandardCharsets.UTF_8);
        byte[] source = java.util.Arrays.copyOf(valid, valid.length + 2);
        source[valid.length] = (byte) 0xff; source[valid.length + 1] = '\n';
        Files.write(path, source);
        assertThrows(IOException.class, () -> reader(AnnotationPreviewReader.Format.GFF).read(path, null, () -> {}));
        source[valid.length] = 0;
        Files.write(path, source);
        assertThrows(IOException.class, () -> reader(AnnotationPreviewReader.Format.GFF).read(path, null, () -> {}));
    }

    @Test public void aReaderCanServeConcurrentFilesWithoutSharingMetadata() throws Exception {
        var first = file("one.gff", "# one\n" + FEATURE + "\n");
        var second = file("two.gff", "# two\n" + FEATURE + "\n");
        var reader = reader(AnnotationPreviewReader.Format.GFF);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(() -> reader.read(first, null, () -> {}));
            var b = executor.submit(() -> reader.read(second, null, () -> {}));
            assertEquals(List.of("# one"), a.get(10, TimeUnit.SECONDS).header().metadata());
            assertEquals(List.of("# two"), b.get(10, TimeUnit.SECONDS).header().metadata());
        }
    }

    @Test public void changedSnapshotsAndCancellationCannotReuseOpenReaders() throws Exception {
        var path = file("mutable.gff", (FEATURE + "\n").repeat(500));
        var reader = reader(AnnotationPreviewReader.Format.GFF);
        var first = reader.read(path, null, () -> {});
        Files.writeString(path, FEATURE + "\n");
        assertThrows(IOException.class, () -> reader.read(path, first.next(), () -> {}));
        Files.writeString(path, (FEATURE + "\n").repeat(1000));
        var calls = new AtomicInteger();
        assertThrows(CancellationException.class, () -> reader.read(path, null, () -> { if (calls.incrementAndGet() > 3) throw new CancellationException(); }));
        Files.delete(path);
        assertFalse(Files.exists(path));
    }
}
