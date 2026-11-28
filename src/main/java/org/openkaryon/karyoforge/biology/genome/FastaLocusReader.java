package org.openkaryon.karyoforge.biology.genome;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

/** Existing FAI geometry selects a bounded physical window; preceding FASTA data is never scanned. */
final class FastaLocusReader {
    private static final long MAX_DATA_BYTES = 16L * 1024 * 1024;

    GenomeResult query(Path path, GenomeRegion region, Runnable cancellation) throws IOException {
        cancellation.run();
        var dataBefore = GenomeFiles.snapshot(path);
        var indexes = GenomeFiles.indexes(path);
        Path index = indexes.getFirst();
        var indexSnapshots = new java.util.LinkedHashMap<Path, GenomeFiles.Snapshot>();
        for (var selectedIndex : indexes) indexSnapshots.put(selectedIndex, GenomeFiles.snapshot(selectedIndex));
        var metadata = FastaIndex.select(index, region.contig(), cancellation);
        var selected = metadata.entry();long indexBytes = metadata.bytesRead();
        if (region.end() > selected.length()) throw new IOException("The locus is absent from the FASTA index or outside its contig length.");
        long first, last, span;
        try {
            first = selected.physical(region.start() - 1L);
            last = selected.physical(region.end() - 1L);
            span = Math.addExact(Math.subtractExact(last, first), 1);
        } catch (ArithmeticException invalid) { throw new IOException("FASTA index offsets overflow the supported local range.", invalid); }
        if (first < 0 || span < 1 || span > MAX_DATA_BYTES) throw new IOException("Indexed FASTA window is outside the source or exceeds the 16 MiB read limit.");

        var preview = new ByteArrayOutputStream(GenomeResult.MAX_DETAIL_BYTES);
        long dataBytes, consumed = 0, bases = 0;
        String access;
        try (var source = FastaWindow.open(path, first, last, dataBefore.size(), cancellation)) {
            var buffer = new byte[64 * 1024];
            while (consumed < span) {
                cancellation.run();
                int count = source.read(buffer, (int) Math.min(buffer.length, span - consumed));
                if (count < 0) throw new IOException("FASTA data ended before its indexed locus.");
                for (int position = 0; position < count; position++) {
                    if ((position & 4095) == 0) cancellation.run();
                    int value = buffer[position] & 255;
                    long within = (first + consumed + position - selected.offset()) % selected.width();
                    if (within < selected.bases()) {
                        if (value < 33 || value > 126) throw new IOException("FASTA sequence bytes do not match the indexed ASCII line geometry.");
                        bases++;
                        if (preview.size() < GenomeResult.MAX_DETAIL_BYTES) preview.write(value >= 'a' && value <= 'z' ? value - 32 : value);
                    } else {
                        long gap = selected.width() - selected.bases(), ordinal = within - selected.bases();
                        if (gap == 1 ? value != '\r' && value != '\n' : ordinal == 0 ? value != '\r' : value != '\n') throw new IOException("FASTA line endings do not match its existing index.");
                    }
                }
                consumed += count;
            }
            dataBytes = source.dataBytes(); indexBytes += source.extraIndexBytes(); access = source.access();
        }
        if (bases != region.length()) throw new IOException("Indexed FASTA base count differs from the requested locus.");
        cancellation.run();
        GenomeFiles.unchanged(path, dataBefore);
        for (var entry : indexSnapshots.entrySet()) GenomeFiles.unchanged(entry.getKey(), entry.getValue());
        String detail = preview.toString(StandardCharsets.US_ASCII);
        String label = prefix(region.contig(), GenomeResult.MAX_NAME_BYTES);
        return new GenomeResult(region, access,
                List.of(new GenomeResult.Item("reference", label, region.start(), region.end(), false, detail)),
                List.of("Requested bases: " + bases + "; sequence detail preview capped to 4,096 bytes."), false, dataBytes, indexBytes);
    }

    private static String prefix(String value, int bytes) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.IGNORE).decode(ByteBuffer.wrap(encoded, 0, Math.min(encoded.length, bytes))).toString();
    }
}
