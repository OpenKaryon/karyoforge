package org.openkaryon.karyoforge.biology.variant;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Bounded, source-bound scratch files; only files created by this workspace are reclaimed. */
final class VariantSortFiles implements AutoCloseable {
    static final int KEY_UNITS = 1024, KEY_BLOCK = 12 + KEY_UNITS * 4 + 32;
    record Entry(int row, double number, long offset, int length) {}
    record Run(Path path, int count, VariantSource.Stamp stamp) {}
    final VariantStore store;final VariantOrder.Handle handle;final byte[] binding;final VariantColumns.Budget budget;final Runnable cancellation;
    private final LinkedHashSet<Path> owned = new LinkedHashSet<>();
    VariantSortFiles(VariantStore store, VariantOrder.Handle handle, byte[] binding, long budget, Runnable cancellation) throws IOException {
        if (budget < 1) throw new IllegalArgumentException("Variant sorting requires a positive disk-write budget.");this.store = store;this.handle = handle;this.binding = binding.clone();this.budget = new VariantColumns.Budget(budget);this.cancellation = cancellation;
        int checked = 0, retained = 0;try (var files = Files.newDirectoryStream(store.operationHandle().directory())) {for (Path file : files) {cancellation.run();if (++checked > 16_384) throw new IOException("Variant cache exceeds its flat file bound.");if (file.getFileName().toString().matches("order-[a-f0-9-]{36}\\.meta") && ++retained >= 64) throw new IOException("Release an unused variant order before sorting; at most 64 are retained.");}}
    }
    Path temporary() throws IOException {
        cancellation.run();if (owned.size() >= 128) throw new IOException("Variant sorting exceeds its scratch-file bound.");return store.operationFile("sort-" + handle.id() + "-" + UUID.randomUUID() + ".tmp");
    }
    OutputStream create(Path path) throws IOException {var stream = Files.newOutputStream(path, StandardOpenOption.CREATE_NEW, LinkOption.NOFOLLOW_LINKS);owned.add(path);return stream;}
    void forget(Path path) {owned.remove(path);}
    void remove(Path path) throws IOException {if (!owned.contains(path)) throw new IOException("Variant sorter cannot remove a foreign file.");VariantCache.regular(path);Files.delete(path);owned.remove(path);}
    byte[] hash(byte[] bytes, int length) {var hash = VariantStoreMetadata.digest();hash.update(binding);hash.update(bytes, 0, length);return hash.digest();}
    @Override public void close() throws IOException {IOException failure = null;for (Path path : owned) try {if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {VariantCache.regular(path);Files.delete(path);}}catch (IOException error) {if (failure == null) failure = error;else failure.addSuppressed(error);}owned.clear();if (failure != null) throw failure;}

    final class RunWriter implements AutoCloseable {
        final Path path;private final int expected;private int count;private final DataOutputStream output;private final MessageDigest digest = VariantStoreMetadata.digest();private boolean finished;
        RunWriter(int expected) throws IOException {
            path = temporary();this.expected = expected;output = new DataOutputStream(new DigestOutputStream(new BufferedOutputStream(create(path), 8192), digest));
            try {budget.add(40);output.writeInt(0x4b465352);output.write(binding);output.writeInt(expected);}catch (IOException | RuntimeException | Error failure) {try {output.close();}catch (IOException cleanup) {failure.addSuppressed(cleanup);}throw failure;}
        }
        void add(Entry entry) throws IOException {if (finished || count == expected) throw new IOException("Variant sort run exceeds its expected rows.");if ((count & 1023) == 0) cancellation.run();budget.add(24);output.writeInt(entry.row());output.writeDouble(entry.number());output.writeLong(entry.offset());output.writeInt(entry.length());count++;}
        Run finish() throws IOException {if (finished || count != expected) throw new IOException("Variant sort run is incomplete.");budget.add(32);output.write(digest.digest());output.close();finished = true;return new Run(path, count, VariantSource.Stamp.read(path));}
        @Override public void close() throws IOException {output.close();}
    }
    final class RunReader implements AutoCloseable {
        private final Run run;private final DataInputStream input;private final MessageDigest digest = VariantStoreMetadata.digest();private int read;private boolean verified;
        RunReader(Run run) throws IOException {
            this.run = run;cancellation.run();VariantCache.regular(run.path());run.stamp().check(run.path());if (Files.size(run.path()) != 72L + 24L * run.count()) throw new IOException("Variant sort run length differs.");
            input = new DataInputStream(new DigestInputStream(new BufferedInputStream(Files.newInputStream(run.path(), LinkOption.NOFOLLOW_LINKS), 8192), digest));
            try {if (input.readInt() != 0x4b465352 || !MessageDigest.isEqual(input.readNBytes(32), binding) || input.readInt() != run.count()) throw new IOException("Variant sort run belongs to another order.");}catch (IOException error) {input.close();throw error;}
        }
        Entry next() throws IOException {
            if (read == run.count()) {verify();return null;}if ((read & 1023) == 0) cancellation.run();var entry = new Entry(input.readInt(), input.readDouble(), input.readLong(), input.readInt());read++;
            if (entry.row() < 0 || entry.row() >= handle.selection().rows() || entry.length() < -1 || entry.length() > VariantRecord.MAX_BYTES || entry.length() == -1 && entry.offset() != -1 || entry.length() >= 0 && (entry.offset() < 0 || entry.offset() > Long.MAX_VALUE - entry.length())) throw new IOException("Invalid bounded variant sort entry.");return entry;
        }
        private void verify() throws IOException {if (verified) return;byte[] actual = digest.digest();if (!MessageDigest.isEqual(actual, input.readNBytes(32)) || input.read() != -1) throw new IOException("Variant sort run checksum differs.");run.stamp().check(run.path());cancellation.run();verified = true;}
        @Override public void close() throws IOException {input.close();}
    }

    final class KeyWriter implements AutoCloseable {
        final Path path;private final DataOutputStream output;private final ByteBuffer block = ByteBuffer.allocate(KEY_BLOCK);private long units, blocks;private int used;private boolean finished;
        KeyWriter() throws IOException {path = temporary();output = new DataOutputStream(new BufferedOutputStream(create(path), 8192));}
        Entry key(int row, String value) throws IOException {
            if (value == null || VariantValues.missing(value)) return new Entry(row, Double.NaN, -1, -1);long start = units;int length = 0;
            for (int index = 0; index < value.length();) {int code = value.codePointAt(index);index += Character.charCount(code);if (used == 0) {block.clear();block.putLong(blocks).putInt(0);}block.putInt(Character.toLowerCase(Character.toUpperCase(code)));used++;units++;length++;if (used == KEY_UNITS) flush();if ((length & 1023) == 0) cancellation.run();}
            return new Entry(row, Double.NaN, start, length);
        }
        private void flush() throws IOException {
            cancellation.run();budget.add(KEY_BLOCK);block.putInt(8, used);Arrays.fill(block.array(), 12 + used * 4, 12 + KEY_UNITS * 4, (byte) 0);byte[] hash = hash(block.array(), KEY_BLOCK - 32);System.arraycopy(hash, 0, block.array(), KEY_BLOCK - 32, 32);output.write(block.array());blocks++;used = 0;
        }
        Keys finish() throws IOException {if (finished) throw new IOException("Variant sort keys already finished.");if (used != 0) flush();output.close();finished = true;return new Keys(path, units, blocks, VariantSource.Stamp.read(path));}
        @Override public void close() throws IOException {output.close();}
    }
    record Keys(Path path, long units, long blocks, VariantSource.Stamp stamp) {}
    final class KeyReader implements AutoCloseable {
        private final Keys keys;private final FileChannel channel;private final LinkedHashMap<Long, int[]> blocks = new LinkedHashMap<>(8, .75f, true);
        KeyReader(Keys keys) throws IOException {this.keys = keys;VariantCache.regular(keys.path());keys.stamp().check(keys.path());if (keys.blocks() != (keys.units() + KEY_UNITS - 1) / KEY_UNITS || Files.size(keys.path()) != Math.multiplyExact(keys.blocks(), KEY_BLOCK)) throw new IOException("Variant key spool length differs.");channel = FileChannel.open(keys.path(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);}
        private int[] block(long index) throws IOException {
            cancellation.run();var cached = blocks.get(index);if (cached != null) return cached;if (index < 0 || index >= keys.blocks()) throw new IOException("Variant sort key is outside its spool.");
            var buffer = ByteBuffer.allocate(KEY_BLOCK);long position = Math.multiplyExact(index, KEY_BLOCK);while (buffer.hasRemaining()) {if (channel.read(buffer, position + buffer.position()) < 0) throw new IOException("Truncated variant key spool.");cancellation.run();}buffer.flip();int width = (int) Math.min(KEY_UNITS, keys.units() - index * KEY_UNITS);
            if (buffer.getLong() != index || buffer.getInt() != width || !MessageDigest.isEqual(hash(buffer.array(), KEY_BLOCK - 32), Arrays.copyOfRange(buffer.array(), KEY_BLOCK - 32, KEY_BLOCK))) throw new IOException("Variant key spool checksum or shape differs.");
            int[] codes = new int[KEY_UNITS];for (int at = 0; at < KEY_UNITS; at++) {int code = buffer.getInt();if (at < width ? code < 0 || code > Character.MAX_CODE_POINT : code != 0) throw new IOException("Invalid variant sort key code point or padding.");codes[at] = code;}if (blocks.size() == 4) blocks.remove(blocks.keySet().iterator().next());blocks.put(index, codes);return codes;
        }
        int compare(Entry left, Entry right) throws IOException {
            if (left.offset() > keys.units() - left.length() || right.offset() > keys.units() - right.length()) throw new IOException("Variant sort key range exceeds its spool.");int length = Math.min(left.length(), right.length());
            for (int at = 0; at < length;) {long a = left.offset() + at, b = right.offset() + at;int ai = (int) (a % KEY_UNITS), bi = (int) (b % KEY_UNITS);var aa = block(a / KEY_UNITS);var bb = block(b / KEY_UNITS);int count = Math.min(length - at, Math.min(KEY_UNITS - ai, KEY_UNITS - bi));for (int index = 0; index < count; index++) {int result = Integer.compare(aa[ai + index], bb[bi + index]);if (result != 0) return result;}at += count;}
            return Integer.compare(left.length(), right.length());
        }
        void verify() throws IOException {blocks.clear();for (long index = 0; index < keys.blocks(); index++) block(index);keys.stamp().check(keys.path());cancellation.run();}
        @Override public void close() throws IOException {channel.close();}
    }
}
