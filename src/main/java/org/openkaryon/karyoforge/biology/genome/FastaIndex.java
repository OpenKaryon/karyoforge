package org.openkaryon.karyoforge.biology.genome;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Shared bounded FAI geometry for locus previews and explicit CRAM reference windows. */
final class FastaIndex {
    private static final long MAX_INDEX_BYTES = 8L * 1024 * 1024;
    record Entry(long length, long offset, long bases, long width) {
        long physical(long base) { return Math.addExact(offset, Math.addExact(Math.multiplyExact(base / bases, width), base % bases)); }
    }
    record Selected(Entry entry, long bytesRead) {}
    private FastaIndex() {}
    static Selected select(Path index, String contig, Runnable cancellation) throws IOException {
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
                if (fields[0].equals(contig)) {
                    if (selected != null) throw new IOException("The FASTA index contains the selected contig more than once.");
                    selected = row;
                }
            }
            indexBytes = input.bytesRead;
        }
        if (selected == null) throw new IOException("The selected contig is absent from the FASTA index.");
        return new Selected(selected, indexBytes);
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
