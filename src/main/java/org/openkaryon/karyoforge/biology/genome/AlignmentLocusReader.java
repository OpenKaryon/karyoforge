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

/** Shared bounded alignment records preserve spans, strand and literal read details. */
final class AlignmentLocusReader {
    GenomeResult query(Path source, Path index, GenomeRegion region, IndexedCramReference reference, Runnable cancellation) throws IOException {
        cancellation.run();var before = GenomeFiles.snapshot(source);var indexed = GenomeFiles.snapshot(index);boolean cram = reference != null;
        try (var data = new LocalHtsInput(source, 128L * 1024 * 1024, !cram, cancellation);
             var metadata = new LocalHtsInput(index, 64L * 1024 * 1024, false, cancellation)) {
            var factory = SamReaderFactory.makeDefault().setUseAsyncIo(false).validationStringency(ValidationStringency.STRICT)
                    .enable(SamReaderFactory.Option.VALIDATE_CRC_CHECKSUMS);
            if (reference != null) factory.referenceSource(reference);
            try (var reader = factory.open(SamInputResource.of(data).index(metadata))) {
                if (!reader.hasIndex()) throw new IOException("A readable alignment index is required; no sequential fallback is used.");
                var contig = reader.getFileHeader().getSequenceDictionary().getSequence(region.contig());
                if (contig == null || region.end() > contig.getSequenceLength()) throw new IOException("The locus is absent from the alignment dictionary or exceeds its contig length.");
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
                var notes = new ArrayList<>(List.of("Sort order: " + reader.getFileHeader().getSortOrder(), "Contig length: " + contig.getSequenceLength(),
                        "Read details retain at most 1,024 bases and 1,024 CIGAR bytes."));
                if (cram) notes.add("Reference: " + reference.source().getFileName() + "; reference bytes: " + reference.dataBytes());
                return new GenomeResult(region, cram ? "CRAI indexed overlap query; explicit local reference" : "BAM index overlap query", items,
                        notes, limited, data.bytesRead() + (cram ? reference.dataBytes() : 0), metadata.bytesRead() + (cram ? reference.indexBytes() : 0));
            }
        } catch (SAMException | IllegalArgumentException failure) { throw new IOException("Cannot query the selected indexed alignment: " + failure.getMessage(), failure); }
    }
    private static String prefix(String value, int bytes) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.IGNORE)
                .decode(ByteBuffer.wrap(encoded, 0, Math.min(bytes, encoded.length))).toString();
    }
}
