package org.openkaryon.karyoforge.biology.variant;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Column buffers share one heap budget and a bounded LRU of append channels. */
final class VariantColumns implements AutoCloseable {
    record Statistics(VariantSchema.Kind[] kinds, long[] present, int[] dictionaries, byte[][] numberHashes, byte[][] codeHashes, byte[][] dictionaryHashes) {}
    static final class Budget {
        private final long maximum;private long written;
        Budget(long maximum) {this.maximum = maximum;}
        void add(long bytes) throws IOException {if (bytes < 0 || bytes > maximum - written) throw new IOException("Variant cache reached its cumulative disk-write budget.");written += bytes;}
        long written() {return written;}
    }
    private final class Output {
        private final Path file;private final byte[] bytes;private final java.security.MessageDigest digest = VariantStoreMetadata.digest();private int size;private boolean discarded;
        Output(String name, int capacity) throws IOException {file = lease.path(name);Files.createFile(file);bytes = new byte[capacity];}
        void integer(int value) throws IOException {put(value & 0xffffffffL, 4);}
        void number(double value) throws IOException {put(Double.doubleToLongBits(value), 8);}
        void position(long value) throws IOException {put(value, 8);}
        private void put(long value, int count) throws IOException {
            if (discarded) throw new IOException("Variant column was discarded.");budget.add(count);if (size + count > bytes.length) flush();
            for (int index = count - 1; index >= 0; index--) bytes[size++] = (byte) (value >>> (index * 8));
        }
        void flush() throws IOException {if (discarded || size == 0) return;append(file, bytes, size);digest.update(bytes, 0, size);size = 0;}
        void discard() throws IOException {discarded = true;size = 0;forget(file);Files.deleteIfExists(file);}
    }
    private final VariantCache.Lease lease;
    private final VariantSchema schema;
    private final VariantStore.Limits limits;
    private final Budget budget;
    private final Output[] numbers, codes;
    private final Output offsets;
    private final List<Map<String, Integer>> dictionaries = new ArrayList<>();
    private final List<List<String>> values = new ArrayList<>();
    private final long[] retained, present, numeric;
    private final LinkedHashMap<Path, FileChannel> channels = new LinkedHashMap<>(16, .75f, true);
    private long dictionaryBytes;
    private boolean closed;
    VariantColumns(VariantCache.Lease lease, VariantSchema schema, VariantStore.Limits limits, Budget budget) throws IOException {
        this.lease = lease;this.schema = schema;this.limits = limits;this.budget = budget;int count = schema.columns().size(), streams = 1;
        for (int index = 0; index < count; index++) streams += schema.undecided(index) ? 2 : 1;
        if (limits.bufferBytes() / streams < 8) throw new IOException("Variant column buffer budget is too small for this schema.");
        int capacity = Math.min(8192, limits.bufferBytes() / streams / 8 * 8);
        numbers = new Output[count];codes = new Output[count];retained = new long[count];present = new long[count];numeric = new long[count];
        for (int index = 0; index < count; index++) {
            boolean number = schema.columns().get(index).kind() == VariantSchema.Kind.NUMBER, pending = schema.undecided(index);
            if (number || pending) numbers[index] = new Output(index + ".num", capacity);
            if (!number || pending) {codes[index] = new Output(index + ".txt", capacity);dictionaries.add(new HashMap<>());values.add(new ArrayList<>());}
            else {dictionaries.add(null);values.add(null);}
        }
        offsets = new Output("offsets", capacity);
    }
    static long cost(String value) {return 128L + 4L * value.length();}
    void add(String text, long position, int bytes, int checksum, Runnable cancellation) throws IOException {
        String[] row = schema.parse(text, cancellation).values();
        for (int index = 0; index < row.length; index++) {
            cancellation.run();String value = row[index];boolean missing = VariantValues.missing(value);if (!missing) present[index]++;
            if (numbers[index] != null) {numbers[index].number(VariantValues.number(value));if (!missing && VariantValues.numeric(value)) numeric[index]++;}
            if (codes[index] == null) continue;
            if (missing) {codes[index].integer(-1);continue;}
            var dictionary = dictionaries.get(index);Integer code = dictionary.get(value);
            if (code == null) {
                long cost = cost(value);
                if (dictionary.size() == limits.dictionaryEntries() || cost > limits.dictionaryBytes() - dictionaryBytes) {drop(index);continue;}
                code = dictionary.size();dictionary.put(value, code);values.get(index).add(value);retained[index] += cost;dictionaryBytes += cost;
            }
            codes[index].integer(code);
        }
        offsets.position(position);offsets.integer(bytes);offsets.integer(checksum);
    }
    private void drop(int index) throws IOException {codes[index].discard();codes[index] = null;dictionaryBytes -= retained[index];retained[index] = 0;dictionaries.set(index, null);values.set(index, null);}
    Statistics finish(int rows, Runnable cancellation) throws IOException {
        var kinds = new VariantSchema.Kind[numbers.length];int[] sizes = new int[numbers.length];byte[][] numberHashes = new byte[numbers.length][], codeHashes = new byte[numbers.length][], dictionaryHashes = new byte[numbers.length][];
        for (int index = 0; index < kinds.length; index++) {
            cancellation.run();kinds[index] = schema.undecided(index) ? present[index] > 0 && present[index] == numeric[index] ? VariantSchema.Kind.NUMBER : VariantSchema.Kind.TEXT : schema.columns().get(index).kind();
            if (kinds[index] == VariantSchema.Kind.NUMBER && codes[index] != null) drop(index);
            if (kinds[index] == VariantSchema.Kind.TEXT && numbers[index] != null) {numbers[index].discard();numbers[index] = null;}
            sizes[index] = values.get(index) == null ? -1 : values.get(index).size();
            if (sizes[index] >= 0) {
                Path path = lease.path(index + ".dict");
                var digest = VariantStoreMetadata.digest();
                try (var output = new DataOutputStream(new BufferedOutputStream(new java.security.DigestOutputStream(Files.newOutputStream(path, StandardOpenOption.CREATE_NEW), digest), 8192))) {
                    for (String value : values.get(index)) {cancellation.run();byte[] bytes = value.getBytes(java.nio.charset.StandardCharsets.UTF_8);budget.add(4L + bytes.length);output.writeInt(bytes.length);output.write(bytes);}
                }
                dictionaryHashes[index] = digest.digest();
            }
        }
        offsets.flush();for (var output : numbers) if (output != null) output.flush();for (var output : codes) if (output != null) output.flush();
        for (int index = 0; index < kinds.length; index++) {numberHashes[index] = numbers[index] == null ? null : numbers[index].digest.digest();codeHashes[index] = codes[index] == null ? null : codes[index].digest.digest();}
        close();return new Statistics(kinds, present.clone(), sizes, numberHashes, codeHashes, dictionaryHashes);
    }
    private void append(Path path, byte[] bytes, int count) throws IOException {
        var channel = channels.get(path);
        if (channel == null) {
            if (channels.size() == limits.channels()) {Path oldest = channels.keySet().iterator().next();forget(oldest);}
            VariantCache.regular(path);channel = FileChannel.open(path, StandardOpenOption.WRITE, StandardOpenOption.APPEND, java.nio.file.LinkOption.NOFOLLOW_LINKS);channels.put(path, channel);
        }
        var buffer = ByteBuffer.wrap(bytes, 0, count);while (buffer.hasRemaining()) channel.write(buffer);
    }
    private void forget(Path path) throws IOException {var channel = channels.remove(path);if (channel != null) channel.close();}
    @Override public void close() throws IOException {
        if (closed) return;closed = true;IOException failure = null;
        for (var channel : channels.values()) try {channel.close();} catch (IOException error) {failure = error;}channels.clear();if (failure != null) throw failure;
    }
}
