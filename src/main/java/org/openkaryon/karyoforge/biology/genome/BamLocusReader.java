package org.openkaryon.karyoforge.biology.genome;

import htsjdk.samtools.SAMException;
import htsjdk.samtools.SamInputResource;
import htsjdk.samtools.SamReaderFactory;
import htsjdk.samtools.ValidationStringency;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Existing BAI/CSI indexes drive a strict, local-only BAM overlap query. */
final class BamLocusReader {
    static Path index(Path source) throws IOException {
        var data = GenomeFiles.snapshot(source);
        String stem = source.getFileName().toString().replaceFirst("\\.[^.]+$", "");
        for (String suffix : List.of(".bai", ".csi")) {
            for (Path candidate : List.of(Path.of(source + suffix), source.resolveSibling(stem + suffix))) {
                if (!Files.isRegularFile(candidate)) continue;
                var selected = GenomeFiles.snapshot(candidate);
                if (selected.modified().compareTo(data.modified()) < 0) throw new IOException("The BAM index is older than its source.");
                if (selected.size() > 64L * 1024 * 1024) throw new IOException("The BAM index exceeds its 64 MiB limit.");
                return candidate;
            }
        }
        throw new IOException("An existing .bai or .csi BAM index is required. Prepare a consistent index explicitly.");
    }
    GenomeResult query(Path source, GenomeRegion region, Runnable cancellation) throws IOException {
        cancellation.run();var before = GenomeFiles.snapshot(source);Path index = index(source);var indexed = GenomeFiles.snapshot(index);
        try (var data = new LocalHtsInput(source, 128L * 1024 * 1024, true, cancellation);
             var metadata = new LocalHtsInput(index, 64L * 1024 * 1024, false, cancellation)) {
            var factory = SamReaderFactory.makeDefault().setUseAsyncIo(false).validationStringency(ValidationStringency.STRICT)
                    .enable(SamReaderFactory.Option.VALIDATE_CRC_CHECKSUMS);
            try (var reader = factory.open(SamInputResource.of(data).index(metadata))) {
                if (!reader.hasIndex()) throw new IOException("A readable BAM index is required; no sequential fallback is used.");
                var contig = reader.getFileHeader().getSequenceDictionary().getSequence(region.contig());
                if (contig == null || region.end() > contig.getSequenceLength()) throw new IOException("The locus is absent from the BAM dictionary or exceeds its contig length.");
                var items = new ArrayList<GenomeResult.Item>();boolean limited = false;
                try (var records = reader.query(region.contig(), region.start(), region.end(), false)) {
                    while (records.hasNext()) {
                        cancellation.run();
                        if (items.size() == GenomeResult.MAX_ITEMS) { limited = true;break; }
                        var record = records.next();
                        String details = "CIGAR=" + prefix(record.getCigarString(), 1024) + "; MAPQ=" + record.getMappingQuality()
                                + "; FLAGS=" + record.getFlags() + "; bases=" + new String(record.getReadBases(), 0, Math.min(1024, record.getReadLength()), StandardCharsets.US_ASCII);
                        items.add(new GenomeResult.Item("read", prefix(record.getReadName(), GenomeResult.MAX_NAME_BYTES), record.getAlignmentStart(), record.getAlignmentEnd(), record.getReadNegativeStrandFlag(), details));
                    }
                }
                cancellation.run();GenomeFiles.unchanged(source, before);GenomeFiles.unchanged(index, indexed);
                return new GenomeResult(region, "BAM index overlap query", items,
                        List.of("Sort order: " + reader.getFileHeader().getSortOrder(), "Contig length: " + contig.getSequenceLength(),
                                "Read details retain at most 1,024 bases and 1,024 CIGAR bytes."), limited, data.bytesRead(), metadata.bytesRead());
            }
        } catch (SAMException | IllegalArgumentException failure) { throw new IOException("Cannot query the selected indexed BAM: " + failure.getMessage(), failure); }
    }
    private static String prefix(String value, int bytes) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.IGNORE)
                .decode(ByteBuffer.wrap(encoded, 0, Math.min(bytes, encoded.length))).toString();
    }
}
