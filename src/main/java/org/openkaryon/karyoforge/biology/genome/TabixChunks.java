package org.openkaryon.karyoforge.biology.genome;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

/** Stream only bounded index metadata and selected chunks; never read genomic source data. */
final class TabixChunks {
    static final long MAX_INDEX_BYTES = 64L * 1024 * 1024;
    static final int MAX_CHUNKS = 16_384, MAX_NAMES = 1024 * 1024;
    record Chunk(long start, long end) {}
    record Selection(List<Chunk> chunks, String kind, long rawBytes, long decodedBytes) {
        Selection { chunks = List.copyOf(chunks); }
    }
    private TabixChunks() {}

    static Selection read(Path path, GenomeRegion region, Runnable cancellation) throws IOException {
        cancellation.run();
        var before = GenomeFiles.snapshot(path);
        if (before.size() > MAX_INDEX_BYTES) throw new IOException("The genomic index exceeds its 64 MiB file limit.");
        try (var raw = new Budget(Files.newInputStream(path), before.size(), cancellation);
             var buffered = new BufferedInputStream(raw, 32 * 1024)) {
            buffered.mark(2); int first = buffered.read(), second = buffered.read(); buffered.reset();
            InputStream transport = first == 31 && second == 139 ? new GZIPInputStream(buffered, 32 * 1024) : buffered;
            try (var decoded = new Budget(transport, -1, cancellation); var input = new DataInputStream(decoded)) {
                byte[] magic = bytes(input, 4, decoded);
                boolean csi = java.util.Arrays.equals(magic, new byte[]{'C','S','I',1});
                boolean tbi = java.util.Arrays.equals(magic, new byte[]{'T','B','I',1});
                if (!csi && !tbi) throw new IOException("An existing TBI or text CSI index is required.");
                int shift = 14, depth = 5, references;
                byte[] names;
                if (csi) {
                    shift = integer(input); depth = integer(input); int auxiliary = integer(input);
                    if (shift < 0 || shift > 30 || depth < 0 || depth > 10 || shift + 3 * depth > 62
                            || auxiliary < 28 || auxiliary > MAX_NAMES) throw new IOException("Invalid text CSI geometry or auxiliary metadata.");
                    byte[] metadata = bytes(input, auxiliary, decoded);
                    int length = ByteBuffer.wrap(metadata, 24, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
                    if (length < 0 || length > auxiliary - 28) throw new IOException("Invalid CSI contig name length.");
                    names = java.util.Arrays.copyOfRange(metadata, 28, 28 + length);
                    references = integer(input);
                } else {
                    references = integer(input); bytes(input, 24, decoded);
                    int length = integer(input);
                    if (length < 0 || length > MAX_NAMES) throw new IOException("TBI contig names exceed 1 MiB.");
                    names = bytes(input, length, decoded);
                }
                if (references < 0 || references > 100_000) throw new IOException("Invalid TBI/CSI reference count.");
                int wanted = wanted(names, references, region.contig());
                var merged = chunks(input, decoded, csi, shift, depth, wanted, region, cancellation);
                cancellation.run(); GenomeFiles.unchanged(path, before);
                return new Selection(merged, csi ? "CSI" : "TBI", raw.consumed, decoded.consumed);
            }
        }
    }
    static Selection readBinaryCsi(Path path, int target, GenomeRegion region, Runnable cancellation) throws IOException {
        cancellation.run();var before = GenomeFiles.snapshot(path);
        if (before.size() > MAX_INDEX_BYTES) throw new IOException("The CSI index exceeds its 64 MiB file limit.");
        try (var raw = new Budget(Files.newInputStream(path), before.size(), cancellation);
             var buffered = new BufferedInputStream(raw, 32 * 1024)) {
            buffered.mark(2);int first = buffered.read(), second = buffered.read();buffered.reset();
            InputStream transport = first == 31 && second == 139 ? new GZIPInputStream(buffered, 32 * 1024) : buffered;
            try (var decoded = new Budget(transport, -1, cancellation);var input = new DataInputStream(decoded)) {
                if (!java.util.Arrays.equals(bytes(input, 4, decoded), new byte[]{'C','S','I',1})) throw new IOException("An existing binary CSI index is required.");
                int shift = integer(input), depth = integer(input), auxiliary = integer(input);
                if (shift < 0 || shift > 30 || depth < 0 || depth > 10 || shift + 3 * depth > 62 || auxiliary < 0 || auxiliary > MAX_NAMES)
                    throw new IOException("Invalid binary CSI geometry or auxiliary metadata.");
                bytes(input, auxiliary, decoded);int references = integer(input);
                if (references < 0 || references > 100_000 || target < 0 || target >= references) throw new IOException("CSI reference count differs from the BCF dictionary.");
                var selected = chunks(input, decoded, true, shift, depth, target, region, cancellation);
                cancellation.run();GenomeFiles.unchanged(path, before);
                return new Selection(selected, "CSI", raw.consumed, decoded.consumed);
            }
        }
    }
    private static List<Chunk> chunks(DataInputStream input, Budget decoded, boolean csi, int shift, int depth,
                                      int wanted, GenomeRegion region, Runnable cancellation) throws IOException {
        var selected = new ArrayList<Chunk>();
        if (wanted >= 0) {
            long coverage = 1L << (shift + 3 * depth);
            long start = region.start() - 1L, end = Math.min(region.end() - 1L, coverage - 1);
            for (int reference = 0; reference <= wanted; reference++) {
                cancellation.run();
                int bins = integer(input);
                if (bins < 0 || bins > 1_000_000) throw new IOException("Invalid TBI/CSI bin count.");
                for (int ordinal = 0; ordinal < bins; ordinal++) {
                    cancellation.run();
                    long bin = Integer.toUnsignedLong(integer(input));
                    if (csi) number(input);
                    int count = integer(input);
                    if (count < 0 || count > 1_000_000) throw new IOException("Invalid TBI/CSI chunk count.");
                    decoded.require(16L * count);
                    boolean match = reference == wanted && start <= end && matches(bin, shift, depth, start, end);
                    for (int chunk = 0; chunk < count; chunk++) {
                        cancellation.run();
                        long begin = number(input), finish = number(input);
                        if (!match) continue;
                        if (begin < 0 || finish < 0 || begin > finish) throw new IOException("The selected genomic chunk has unsupported or reversed virtual offsets.");
                        if (begin == finish) continue;
                        if (selected.size() == MAX_CHUNKS) throw new IOException("The selected genomic chunks exceed 16,384 entries.");
                        selected.add(new Chunk(begin, finish));
                    }
                }
                if (!csi) {
                    int intervals = integer(input);
                    if (intervals < 0 || intervals > 8_000_000) throw new IOException("Invalid TBI linear interval count.");
                    skip(input, 8L * intervals, decoded, cancellation);
                }
            }
        }
        selected.sort(java.util.Comparator.comparingLong(Chunk::start));
        var merged = new ArrayList<Chunk>();
        for (var chunk : selected) {
            if (merged.isEmpty() || chunk.start() > merged.getLast().end()) merged.add(chunk);
            else {
                var previous = merged.removeLast();
                merged.add(new Chunk(previous.start(), Math.max(previous.end(), chunk.end())));
            }
        }
        return merged;
    }
    private static int wanted(byte[] names, int references, String wanted) throws IOException {
        if (names.length == 0 && references == 0) return -1;
        if (names.length == 0 || names[names.length - 1] != 0) throw new IOException("TBI/CSI names must be zero terminated.");
        String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(names)).toString();
        String[] contigs = text.substring(0, text.length() - 1).split("\u0000", -1);
        if (contigs.length != references) throw new IOException("TBI/CSI contig names differ from the declared reference count.");
        int selected = -1;
        for (int index = 0; index < contigs.length; index++) {
            if (contigs[index].isEmpty()) throw new IOException("TBI/CSI contig names cannot be empty.");
            if (contigs[index].equals(wanted)) {
                if (selected != -1) throw new IOException("The selected contig occurs more than once in the index.");
                selected = index;
            }
        }
        return selected;
    }
    private static boolean matches(long bin, int minimumShift, int depth, long start, long end) {
        long first = 0;
        for (int level = 0; level <= depth; level++) {
            int shift = minimumShift + 3 * (depth - level);
            if (bin >= first + (start >> shift) && bin <= first + (end >> shift)) return true;
            first += 1L << (3 * level);
        }
        return false;
    }
    private static int integer(DataInputStream input) throws IOException { return Integer.reverseBytes(input.readInt()); }
    private static long number(DataInputStream input) throws IOException { return Long.reverseBytes(input.readLong()); }
    private static byte[] bytes(DataInputStream input, int size, Budget budget) throws IOException {
        budget.require(size);byte[] result = input.readNBytes(size);
        if (result.length != size) throw new IOException("Truncated TBI/CSI index.");return result;
    }
    private static void skip(DataInputStream input, long size, Budget budget, Runnable cancellation) throws IOException {
        budget.require(size);byte[] buffer = new byte[8192];
        while (size > 0) { cancellation.run();int count = input.read(buffer, 0, (int) Math.min(size, buffer.length));
            if (count < 0) throw new IOException("Truncated TBI linear index.");size -= count; }
    }
    private static final class Budget extends FilterInputStream {
        private final long exactSize;
        private final Runnable cancellation;
        private long consumed;
        Budget(InputStream source, long exactSize, Runnable cancellation) { super(source);this.exactSize = exactSize;this.cancellation = cancellation; }
        void require(long count) throws IOException {
            if (count < 0 || count > MAX_INDEX_BYTES - consumed) throw new IOException("The genomic index reached its 64 MiB decode/read budget.");
        }
        @Override public int read() throws IOException {
            if (exactSize >= 0 && consumed == exactSize) return -1;
            require(1);if ((consumed & 4095) == 0) cancellation.run();int value = in.read();if (value >= 0) consumed++;return value;
        }
        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            java.util.Objects.checkFromIndexSize(offset, length, buffer.length);if (length == 0) return 0;
            if (exactSize >= 0 && consumed == exactSize) return -1;
            require(1);cancellation.run();int count = in.read(buffer, offset, (int) Math.min(length, MAX_INDEX_BYTES - consumed));
            if (count > 0) consumed += count;return count;
        }
    }
}
