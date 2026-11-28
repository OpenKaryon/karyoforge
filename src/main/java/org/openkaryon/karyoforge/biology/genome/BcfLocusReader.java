package org.openkaryon.karyoforge.biology.genome;

import htsjdk.tribble.TribbleException;
import htsjdk.tribble.readers.PositionalBufferedStream;
import htsjdk.variant.vcf.VCFEncoder;
import org.openkaryon.karyoforge.data.preview.IndexedBgzfInput;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Official BCF2.2 values over existing CSI chunks, without vendor path or index resolution. */
final class BcfLocusReader {
    static final long MAX_DATA_BYTES = 128L * 1024 * 1024;
    static Path index(Path path) throws IOException {
        var source = GenomeFiles.snapshot(path);String stem = path.getFileName().toString().replaceFirst("\\.[^.]+$", "");
        for (Path candidate : List.of(Path.of(path + ".csi"), path.resolveSibling(stem + ".csi"))) {
            if (!Files.isRegularFile(candidate)) continue;var metadata = GenomeFiles.snapshot(candidate);
            if (metadata.size() > TabixChunks.MAX_INDEX_BYTES) throw new IOException("The BCF CSI index exceeds its 64 MiB file limit.");
            if (metadata.modified().compareTo(source.modified()) < 0) throw new IOException("The BCF CSI index is older than its source.");
            return candidate;
        }
        throw new IOException("An existing .csi index is required for BCF 2.2. Prepare a consistent index explicitly.");
    }
    GenomeResult query(Path path, GenomeRegion region, Runnable cancellation) throws IOException {
        cancellation.run();var before = GenomeFiles.snapshot(path);Path index = index(path);var indexed = GenomeFiles.snapshot(index);
        try (var input = new IndexedBgzfInput(path, 0, MAX_DATA_BYTES, cancellation)) {
            var header = BcfHeader.read(input, cancellation);int reference = header.contigs().getIndex(region.contig());
            var selected = TabixChunks.readBinaryCsi(index, reference, region, cancellation);
            long firstRecord = input.virtualOffset(), decoded = 0;boolean limited = false, valuesLimited = false;
            var items = new ArrayList<GenomeResult.Item>();var encoder = new VCFEncoder(header.codec().encoderHeader(header.header()), false, true);
            for (var chunk : selected.chunks()) {
                if (chunk.start() < firstRecord || (chunk.start() >>> 16) >= before.size() || (chunk.end() >>> 16) > before.size()
                        || (chunk.end() >>> 16) == before.size() && (chunk.end() & 0xffff) != 0)
                    throw new IOException("The BCF CSI chunk is outside its local record data.");
                input.seek(chunk.start());
                while (input.virtualOffset() < chunk.end()) {
                    cancellation.run();byte[] sizes = BcfHeader.exact(input, 8);var lengths = ByteBuffer.wrap(sizes).order(ByteOrder.LITTLE_ENDIAN);
                    int shared = lengths.getInt(), individual = lengths.getInt();long bytes = 8L + shared + individual;
                    if (shared < 24 || individual < 0 || (long) shared + individual > BcfPreviewFrame.MAX_RECORD)
                        throw new IOException("The BCF record exceeds its 16 MiB limit or has invalid lengths.");
                    if (bytes > MAX_DATA_BYTES - decoded) throw new IOException("BCF selected records exceed the 128 MiB decode budget. Narrow the locus.");
                    decoded += bytes;byte[] site = BcfHeader.exact(input, shared), genotypes = BcfHeader.exact(input, individual);
                    if (input.virtualOffset() > chunk.end()) throw new IOException("The BCF CSI chunk ends inside a record.");
                    var core = ByteBuffer.wrap(site).order(ByteOrder.LITTLE_ENDIAN);int rid = core.getInt(), position = core.getInt(), span = core.getInt();
                    long start = position + 1L, end = start + span - 1L;
                    if (start < 1 || span < 1 || end > Integer.MAX_VALUE) throw new IOException("Invalid BCF record coordinates.");
                    if (rid != reference || start > region.end() || end < region.start()) continue;
                    if (items.size() == GenomeResult.MAX_ITEMS) { limited = true;break; }
                    var frame = BcfPreviewFrame.prepare(site, genotypes, header.sourceSamples(), cancellation);valuesLimited |= frame.valuesLimited();
                    try (var record = new PositionalBufferedStream(new ByteArrayInputStream(frame.bytes()))) {
                        var variant = header.codec().decode(record);
                        if (!variant.getContig().equals(region.contig()) || variant.getStart() != frame.start()) throw new IOException("The decoded BCF record differs from its local frame.");
                        var detail = new Prefix();encoder.write(detail, variant);
                        items.add(new GenomeResult.Item("variant", prefix(variant.getID(), GenomeResult.MAX_NAME_BYTES), frame.start(), frame.end(), false, prefix(header.codec().restore(detail.value()), GenomeResult.MAX_DETAIL_BYTES)));
                    }
                }
                if (limited) break;
            }
            cancellation.run();GenomeFiles.unchanged(path, before);GenomeFiles.unchanged(index, indexed);
            return new GenomeResult(region, "BCF 2.2 CSI indexed chunk query", items,
                    List.of("Decoded BCF records: " + decoded + " bytes; decoded CSI metadata: " + selected.decodedBytes() + " bytes.",
                            prefix("Samples: " + header.sourceSamples() + "; preview columns in header order: " + String.join(", ", header.header().getGenotypeSamples()), GenomeResult.MAX_DETAIL_BYTES),
                            "Genotypes retain at most 32 samples; INFO/FORMAT vectors and strings retain at most 4,096 elements/bytes.",
                            valuesLimited ? "Record values were shortened before decoding to retain bounded previews." : "VCF-style details use the official codec and encoder; missing, vector-end and phase semantics are retained."),
                    limited, input.bytesRead(), selected.rawBytes());
        } catch (TribbleException | IllegalArgumentException invalid) { throw new IOException("Cannot query the selected BCF/CSI data: " + invalid.getMessage(), invalid); }
    }
    private static String prefix(String text, int limit) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.IGNORE).decode(ByteBuffer.wrap(bytes, 0, Math.min(limit, bytes.length))).toString();
    }
    private static final class Prefix implements Appendable {
        final StringBuilder text = new StringBuilder();
        String value() {
            int end = text.length();return end > 0 && Character.isHighSurrogate(text.charAt(end - 1)) ? text.substring(0, end - 1) : text.toString();
        }
        @Override public Appendable append(CharSequence value) { if (value == null) value = "null";return append(value, 0, value.length()); }
        @Override public Appendable append(CharSequence value, int start, int end) {
            if (value == null) value = "null";
            int retained = Math.min(end - start, GenomeResult.MAX_DETAIL_BYTES + 64 - text.length());if (retained > 0) text.append(value, start, start + retained);return this;
        }
        @Override public Appendable append(char value) { if (text.length() < GenomeResult.MAX_DETAIL_BYTES + 64) text.append(value);return this; }
    }
}
