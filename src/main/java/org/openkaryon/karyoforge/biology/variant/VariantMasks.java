package org.openkaryon.karyoforge.biology.variant;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.UUID;

/** Fixed 8192-row blocks carry match ranks and source/cache-bound SHA-256 checks. */
final class VariantMasks {
    static final int BITS = 8192, BYTES = BITS / 8, BLOCK = 8 + BYTES + 32;
    record Context(UUID cache, byte[] schema, int rows) {
        Context {schema = schema.clone();}
        @Override public byte[] schema() {return schema.clone();}
    }
    record Mask(UUID id, Path path, int rows, int matches, boolean all, VariantSource.Stamp stamp) {
        static Mask constant(int rows, boolean all) {return new Mask(null, null, rows, all ? rows : 0, all, null);}
    }
    private VariantMasks() {}
    static Context context(VariantStore store, Runnable cancellation) throws IOException {
        store.checkUnchanged();Path path = store.operationFile("schema");var before = VariantSource.Stamp.read(path);var digest = VariantStoreMetadata.digest();
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {byte[] buffer = new byte[8192];int count;long bytes = 0;while ((count = input.read(buffer)) >= 0) {cancellation.run();bytes += count;if (bytes > VariantStoreMetadata.MAX_BYTES) throw new IOException("Variant source schema exceeds its metadata bound.");digest.update(buffer, 0, count);}}
        before.check(path);store.checkUnchanged();return new Context(UUID.fromString(store.operationHandle().token()), digest.digest(), store.rows());
    }
    static long blocks(int rows) {return ((long) rows + BITS - 1) / BITS;}
    static int width(Context context, int index) {return (int) Math.min(BITS, context.rows() - (long) index * BITS);}
    static byte[] checksum(Context context, UUID id, byte[] data) {
        var digest = VariantStoreMetadata.digest();var prefix = ByteBuffer.allocate(16 + 16 + 32 + 4);
        prefix.putLong(context.cache().getMostSignificantBits()).putLong(context.cache().getLeastSignificantBits()).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).put(context.schema()).putInt(context.rows());digest.update(prefix.array());digest.update(data, 0, 8 + BYTES);return digest.digest();
    }
    record Block(int prefix, int count, byte[] bits) {
        boolean bit(int index) {return (bits[index >>> 3] & (1 << (index & 7))) != 0;}
    }
    static Block block(FileChannel channel, Context context, Mask mask, int index, Runnable cancellation) throws IOException {
        cancellation.run();if (index < 0 || index >= blocks(context.rows())) throw new IOException("Variant result block is outside its source.");var buffer = ByteBuffer.allocate(BLOCK);long position = (long) index * BLOCK;
        while (buffer.hasRemaining()) {if (channel.read(buffer, position + buffer.position()) < 0) throw new IOException("Truncated variant result block.");cancellation.run();}
        byte[] data = buffer.array();buffer.flip();int storedIndex = buffer.getInt(), prefix = buffer.getInt();
        if (storedIndex != index || prefix < 0 || prefix > mask.matches() || !MessageDigest.isEqual(checksum(context, mask.id(), data), Arrays.copyOfRange(data, 8 + BYTES, BLOCK))) throw new IOException("Variant result block checksum or rank differs.");
        byte[] bits = Arrays.copyOfRange(data, 8, 8 + BYTES);int count = 0, width = width(context, index);
        for (int bit = 0; bit < BITS; bit++) if ((bits[bit >>> 3] & (1 << (bit & 7))) != 0) {if (bit >= width) throw new IOException("Variant result contains rows beyond its source.");count++;}
        if ((long) prefix + count > mask.matches()) throw new IOException("Variant result block exceeds its match count.");return new Block(prefix, count, bits);
    }
    static final class Cursor implements AutoCloseable {
        private final Context context;private final Mask mask;private final FileChannel channel;private final Runnable cancellation;private int next, matched;private Block current;
        Cursor(Context context, Mask mask, Runnable cancellation) throws IOException {
            this.context = context;this.mask = mask;this.cancellation = cancellation;
            if (mask.path() == null) channel = null;
            else {mask.stamp().check(mask.path());VariantCache.regular(mask.path());if (Files.size(mask.path()) != blocks(mask.rows()) * BLOCK) throw new IOException("Variant result file length differs.");channel = FileChannel.open(mask.path(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);}
        }
        boolean next() throws IOException {
            if (next == mask.rows()) throw new IOException("Variant result cursor passed its source.");
            if ((next & (BITS - 1)) == 0) {cancellation.run();if (channel != null) {current = block(channel, context, mask, next / BITS, cancellation);if (current.prefix() != matched) throw new IOException("Variant result ranks are inconsistent.");}}
            boolean value = channel == null ? mask.all() : current.bit(next & (BITS - 1));next++;if (value) matched++;return value;
        }
        void finish() throws IOException {if (next != mask.rows() || matched != mask.matches()) throw new IOException("Variant result count differs from its complete scan.");if (mask.path() != null) mask.stamp().check(mask.path());cancellation.run();}
        @Override public void close() throws IOException {if (channel != null) channel.close();}
    }
    static final class Writer implements AutoCloseable {
        private final Workspace workspace;private final UUID id;private final Path path;private final BufferedOutputStream output;private final byte[] bits = new byte[BYTES];private int rows, matched, prefix;private boolean finished;
        Writer(Workspace workspace) throws IOException {this(workspace, UUID.randomUUID());}
        Writer(Workspace workspace, UUID identity) throws IOException {
            this.workspace = workspace;id = identity;path = workspace.path(id, ".tmp");output = new BufferedOutputStream(Files.newOutputStream(path, StandardOpenOption.CREATE_NEW, LinkOption.NOFOLLOW_LINKS), 8192);workspace.track(path);
        }
        void add(boolean value) throws IOException {
            if (finished || rows == workspace.context.rows()) throw new IOException("Variant result writer passed its source.");if (value) {bits[(rows & (BITS - 1)) >>> 3] |= (byte) (1 << (rows & 7));matched++;}rows++;if ((rows & (BITS - 1)) == 0) flush();
        }
        private void flush() throws IOException {
            workspace.cancellation.run();workspace.budget.add(BLOCK);int index = (rows - 1) / BITS;byte[] data = ByteBuffer.allocate(BLOCK).putInt(index).putInt(prefix).put(bits).array();System.arraycopy(checksum(workspace.context, id, data), 0, data, 8 + BYTES, 32);output.write(data);prefix = matched;Arrays.fill(bits, (byte) 0);
        }
        Mask finish() throws IOException {
            if (finished || rows != workspace.context.rows()) throw new IOException("Variant result writer is incomplete.");if ((rows & (BITS - 1)) != 0) flush();output.close();finished = true;return new Mask(id, path, rows, matched, false, VariantSource.Stamp.read(path));
        }
        @Override public void close() throws IOException {output.close();}
    }
    static final class Workspace implements AutoCloseable {
        final VariantStore store;final Context context;final VariantColumns.Budget budget;final Runnable cancellation;private final LinkedHashSet<Path> files = new LinkedHashSet<>();
        Workspace(VariantStore store, long bytes, Runnable cancellation) throws IOException {
            if (bytes < 1) throw new IllegalArgumentException("Variant filter disk-write budget must be positive.");this.store = store;this.cancellation = cancellation;context = context(store, cancellation);budget = new VariantColumns.Budget(bytes);
            int seen = 0, selections = 0;try (var children = Files.newDirectoryStream(store.operationHandle().directory())) {
                for (Path child : children) {cancellation.run();if (++seen > 16_384) throw new IOException("Variant cache exceeds its flat file limit.");if (child.getFileName().toString().matches("filter-[a-f0-9-]{36}\\.meta") && ++selections >= 64) throw new IOException("Close an unused variant selection before creating another; at most 64 are retained.");}
            }
        }
        Path path(UUID id, String suffix) throws IOException {return store.operationFile("filter-" + id + suffix);}
        void track(Path path) {files.add(path);}
        void forget(Path path) {files.remove(path);}
        Writer writer() throws IOException {cancellation.run();if (files.size() >= 256) throw new IOException("Too many live variant filter intermediates.");return new Writer(this);}
        Writer writer(UUID id) throws IOException {cancellation.run();if (files.size() >= 256) throw new IOException("Too many live variant filter intermediates.");return new Writer(this, id);}
        Cursor cursor(Mask mask) throws IOException {return new Cursor(context, mask, cancellation);}
        void release(Mask mask) throws IOException {if (mask.path() != null && files.contains(mask.path())) {VariantCache.regular(mask.path());Files.delete(mask.path());files.remove(mask.path());}}
        @Override public void close() throws IOException {
            IOException failure = null;for (Path path : files) try {if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {VariantCache.regular(path);Files.delete(path);}}catch (IOException error) {failure = error;}files.clear();if (failure != null) throw failure;
        }
    }
}
