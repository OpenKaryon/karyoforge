package org.openkaryon.karyoforge.biology.genome;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/** Existing FAI geometry selects a bounded physical window; preceding FASTA data is never scanned. */
final class FastaLocusReader {
    private static final long MAX_INDEX_BYTES = 8L * 1024 * 1024;
    private static final long MAX_DATA_BYTES = 16L * 1024 * 1024;
    private record Entry(long length, long offset, long bases, long width) {}

    GenomeResult query(Path path, GenomeRegion region, Runnable cancellation) throws IOException {
        cancellation.run();
        var dataBefore = GenomeFiles.snapshot(path);
        var indexes = GenomeFiles.indexes(path);
        Path index = indexes.getFirst();
        var indexSnapshots = new java.util.LinkedHashMap<Path, GenomeFiles.Snapshot>();
        for (var selectedIndex : indexes) indexSnapshots.put(selectedIndex, GenomeFiles.snapshot(selectedIndex));
        Entry selected = null;
        long indexBytes;
        try (var input = new IndexInput(index, cancellation)) {
            String line;
            while ((line = input.line()) != null) {
                String[] fields = line.split("\t", -1);
                if (fields.length < 5 || fields[0].isEmpty() || fields[0].chars().anyMatch(value -> value == 0 || Character.isWhitespace(value))) throw new IOException("Malformed FASTA index row.");
                Entry row;
                try { row = new Entry(Long.parseLong(fields[1]), Long.parseLong(fields[2]), Long.parseLong(fields[3]), Long.parseLong(fields[4])); }
                catch (NumberFormatException invalid) { throw new IOException("FASTA index geometry must use nonnegative integers.", invalid); }
                if (row.length() < 0 || row.offset() < 0 || row.bases() < 1 || row.width() < row.bases() || row.width() - row.bases() > 2) throw new IOException("Invalid FASTA index line geometry.");
                if (fields[0].equals(region.contig())) {
                    if (selected != null) throw new IOException("The FASTA index contains the selected contig more than once.");
                    selected = row;
                }
            }
            indexBytes = input.bytesRead;
        }
        if (selected == null || region.end() > selected.length()) throw new IOException("The locus is absent from the FASTA index or outside its contig length.");
        long first, last, span;
        try {
            first = physical(selected, region.start() - 1L);
            last = physical(selected, region.end() - 1L);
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

    private static long physical(Entry entry, long base) {
        return Math.addExact(entry.offset(), Math.addExact(Math.multiplyExact(base / entry.bases(), entry.width()), base % entry.bases()));
    }
    private static String prefix(String value, int bytes) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.IGNORE).decode(ByteBuffer.wrap(encoded, 0, Math.min(encoded.length, bytes))).toString();
    }

    private static final class IndexInput implements AutoCloseable {
        private final FileChannel source;
        private final Runnable cancellation;
        private final ByteBuffer buffer = ByteBuffer.allocate(16 * 1024);
        private long bytesRead;
        private int lookahead = -2;
        IndexInput(Path path, Runnable cancellation) throws IOException {
            source = FileChannel.open(path, StandardOpenOption.READ); this.cancellation = cancellation; buffer.limit(0);
        }
        int peek() throws IOException {
            if (lookahead != -2) return lookahead;
            while (!buffer.hasRemaining()) {
                cancellation.run();
                if (bytesRead == MAX_INDEX_BYTES) {
                    if (source.position() < source.size()) throw new IOException("FASTA index exceeds its 8 MiB read budget.");
                    return lookahead = -1;
                }
                buffer.clear(); buffer.limit((int) Math.min(buffer.capacity(), MAX_INDEX_BYTES - bytesRead));
                int count = source.read(buffer); buffer.flip();
                if (count < 0) return lookahead = -1;
                bytesRead += count;
            }
            return lookahead = buffer.get() & 255;
        }
        int take() throws IOException { int value = peek(); lookahead = -2; return value; }
        String line() throws IOException {
            if (peek() == -1) return null;
            var bytes = new ByteArrayOutputStream(4096);
            int value;
            while ((value = take()) != -1 && value != '\r' && value != '\n') {
                if (bytes.size() == 4096) throw new IOException("FASTA index row exceeds 4,096 bytes.");
                bytes.write(value);
            }
            if (value == '\r' && peek() == '\n') take();
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
        }
        @Override public void close() throws IOException { source.close(); }
    }
}
