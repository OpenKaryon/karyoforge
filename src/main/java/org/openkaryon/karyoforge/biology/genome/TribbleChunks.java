package org.openkaryon.karyoforge.biology.genome;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

/** Bounded local Tribble metadata; embedded source names are opaque and never resolved. */
final class TribbleChunks {
    static final long MAX_INDEX_BYTES = 64L * 1024 * 1024;
    record Chunk(long start, long end) {}
    record Selection(List<Chunk> chunks, String kind, long bytesRead) {
        Selection { chunks = List.copyOf(chunks); }
    }
    private TribbleChunks() {}
    static Selection read(Path index, long sourceSize, GenomeRegion region, Runnable cancellation) throws IOException {
        var before = GenomeFiles.snapshot(index);
        if (before.size() > MAX_INDEX_BYTES) throw new IOException("The VCF IDX index exceeds its 64 MiB limit.");
        try (var raw = Files.newInputStream(index);var input = new DataInputStream(new BufferedInputStream(raw, 8192))) {
            var reader = new Reader(input, before.size(), cancellation);
            if (reader.integer() != 1480870228) throw new IOException("An existing Tribble .idx index is required.");
            int type = reader.integer(), version = reader.integer();
            if ((type != 1 && type != 2) || version < 1 || version > 3)
                throw new IOException("Supported VCF IDX indexes are Tribble linear or interval indexes, versions 1 to 3.");
            reader.string();long embeddedSize = reader.number();reader.number();reader.string();int flags = reader.integer();
            if (embeddedSize != -1 && embeddedSize != sourceSize) throw new IOException("The VCF IDX recorded source size differs from the selected file.");
            if (version < 3 && (flags & 0x8000) != 0) {
                int count = reader.count(100_000);
                for (int ordinal = 0;ordinal < count;ordinal++) { reader.string();reader.integer(); }
            }
            if (version >= 3) {
                int count = reader.count(100_000);
                for (int ordinal = 0;ordinal < count;ordinal++) { reader.string();reader.string(); }
            }
            int references = reader.count(100_000);var names = new HashSet<String>();var chunks = new ArrayList<Chunk>();
            for (int reference = 0;reference < references;reference++) {
                String name = reader.string();if (name.isEmpty() || !names.add(name)) throw new IOException("Invalid or repeated VCF IDX contig.");
                boolean wanted = name.equals(region.contig());
                if (type == 1) {
                    int width = reader.integer(), bins = reader.count(8_000_000), longest = reader.integer();
                    int oldLargest = reader.integer(), features = reader.integer();
                    if (width < 1 || longest < 0 || oldLargest < 0 || features < 0) throw new IOException("Invalid linear VCF IDX geometry.");
                    reader.require(8L * (bins + 1L));long previous = reader.offset(sourceSize);
                    long firstBin = Math.max(0L, region.start() - 1L - longest) / width, lastBin = (region.end() - 1L) / width;
                    for (int bin = 0;bin < bins;bin++) {
                        long next = reader.offset(sourceSize);
                        if (next < previous) throw new IOException("Reversed linear VCF IDX offsets.");
                        if (wanted && bin >= firstBin && bin <= lastBin) add(chunks, previous, next);
                        previous = next;
                    }
                } else {
                    int count = reader.count(3_000_000);reader.require(20L * count);
                    for (int ordinal = 0;ordinal < count;ordinal++) {
                        int start = reader.integer(), end = reader.integer();long offset = reader.offset(sourceSize);int size = reader.integer();
                        if (start < 0 || end < start || size < 0 || size > sourceSize - offset)
                            throw new IOException("Invalid interval VCF IDX coordinates or source offsets.");
                        if (wanted && start <= region.end() && end >= region.start() - 1L) add(chunks, offset, offset + size);
                    }
                }
            }
            if (reader.consumed != before.size()) throw new IOException("Unexpected trailing VCF IDX bytes.");
            chunks.sort(Comparator.comparingLong(Chunk::start));var merged = new ArrayList<Chunk>();
            for (var chunk : chunks) {
                if (merged.isEmpty() || chunk.start() > merged.getLast().end()) merged.add(chunk);
                else { var previous = merged.removeLast();merged.add(new Chunk(previous.start(), Math.max(previous.end(), chunk.end()))); }
            }
            cancellation.run();GenomeFiles.unchanged(index, before);
            return new Selection(merged, type == 1 ? "linear" : "interval", reader.consumed);
        }
    }
    private static void add(ArrayList<Chunk> chunks, long start, long end) throws IOException {
        if (start == end) return;
        // Adjacent linear bins can be combined while streaming without retaining millions of bins.
        if (!chunks.isEmpty() && chunks.getLast().end() == start) {
            var previous = chunks.removeLast();chunks.add(new Chunk(previous.start(), end));return;
        }
        if (chunks.size() == 16_384) throw new IOException("Selected VCF IDX chunks exceed 16,384 entries. Narrow the locus.");
        chunks.add(new Chunk(start, end));
    }
    private static final class Reader {
        private final DataInputStream input;
        private final long size;
        private final Runnable cancellation;
        private long consumed;
        Reader(DataInputStream input, long size, Runnable cancellation) { this.input = input;this.size = size;this.cancellation = cancellation; }
        void require(long count) throws IOException {
            cancellation.run();if (count < 0 || count > size - consumed) throw new IOException("Truncated VCF IDX metadata.");
        }
        int integer() throws IOException { require(4);consumed += 4;return Integer.reverseBytes(input.readInt()); }
        long number() throws IOException { require(8);consumed += 8;return Long.reverseBytes(input.readLong()); }
        int count(int maximum) throws IOException {
            int value = integer();if (value < 0 || value > maximum) throw new IOException("Invalid or oversized VCF IDX entry count.");return value;
        }
        long offset(long maximum) throws IOException {
            long value = number();if (value < 0 || value > maximum) throw new IOException("VCF IDX offset is outside the selected source.");return value;
        }
        String string() throws IOException {
            var bytes = new java.io.ByteArrayOutputStream(128);
            while (true) {
                require(1);int value = input.readUnsignedByte();consumed++;
                if (value == 0) return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString();
                if (bytes.size() == 65_536) throw new IOException("VCF IDX string exceeds 64 KiB.");
                bytes.write(value);
            }
        }
    }
}
