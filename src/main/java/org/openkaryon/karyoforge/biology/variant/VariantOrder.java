package org.openkaryon.karyoforge.biology.variant;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** A disk-backed order belongs to one retained selection; it never changes source-ordered filter pages. */
public final class VariantOrder implements AutoCloseable {
    static final int ROWS = 4096, BLOCK = 8 + ROWS * 4 + 32;
    public record Handle(VariantSelection.Handle selection, UUID id, int column, boolean ascending) {
        public Handle {Objects.requireNonNull(selection);Objects.requireNonNull(id);if (column < 0 || column >= VariantSchema.MAX_COLUMNS) throw new IllegalArgumentException("Invalid variant sort column.");}
    }
    private final VariantStore store;private final VariantSelection parent;private final Handle handle;private final Path metadata, data;private final byte[] binding;
    private final VariantSource.Stamp metadataStamp, dataStamp;private boolean closed;
    private VariantOrder(VariantStore store, VariantSelection parent, Handle handle, byte[] metadataBytes) throws IOException {
        this.store = store;this.parent = parent;this.handle = handle;metadata = path(store, handle.id(), ".meta");data = path(store, handle.id(), ".rows");binding = VariantStoreMetadata.digest().digest(metadataBytes);metadataStamp = VariantSource.Stamp.read(metadata);dataStamp = VariantSource.Stamp.read(data);
    }
    public Handle handle() {return handle;}
    static Path path(VariantStore store, UUID id, String suffix) throws IOException {return store.operationFile("order-" + id + suffix);}
    private static byte[] metadata(VariantStore store, Handle handle, Runnable cancellation) throws IOException {
        var context = VariantMasks.context(store, cancellation);if (!context.cache().equals(handle.selection().cache()) || context.rows() != handle.selection().rows() || handle.column() >= store.schema().columns().size()) throw new IOException("Variant order belongs to another source cache or schema.");
        var bytes = new ByteArrayOutputStream();var output = new DataOutputStream(bytes);output.writeInt(0x4b464f52);output.writeInt(1);
        for (UUID id : List.of(context.cache(), handle.selection().id(), handle.id())) {output.writeLong(id.getMostSignificantBits());output.writeLong(id.getLeastSignificantBits());}
        output.write(context.schema());output.writeInt(context.rows());output.writeInt(handle.selection().matches());output.writeInt(handle.column());output.writeBoolean(handle.ascending());output.writeByte(store.schema().columns().get(handle.column()).kind().ordinal());VariantStoreMetadata.string(output, handle.selection().expression());output.flush();output.write(VariantStoreMetadata.digest().digest(bytes.toByteArray()));output.flush();return bytes.toByteArray();
    }
    public static VariantOrder sort(VariantStore store, VariantSelection.Handle selection, int column, boolean ascending, long writeBudget, Runnable cancellation) throws IOException {
        return sort(store, new Handle(selection, UUID.randomUUID(), column, ascending), writeBudget, 32_768, cancellation);
    }
    static VariantOrder sort(VariantStore store, Handle handle, long writeBudget, int runRows, Runnable cancellation) throws IOException {
        cancellation.run();if (runRows < 2 || runRows > 32_768) throw new IllegalArgumentException("Variant sort runs require 2 to 32768 rows.");byte[] meta = metadata(store, handle, cancellation);var parent = VariantSelection.reopen(store, handle.selection(), cancellation);
        vacant(store.operationHandle().directory(), handle.id(), cancellation);
        try (var workspace = new VariantSortFiles(store, handle, VariantStoreMetadata.digest().digest(meta), writeBudget, cancellation)) {
            VariantSort.build(workspace, parent, runRows);store.checkUnchanged();parent.page(handle.selection().matches(), 0, cancellation);cancellation.run();
            Path target = path(store, handle.id(), ".meta");workspace.budget.add(meta.length);try (var output = workspace.create(target)) {output.write(meta);}
            var result = reopen(store, handle, cancellation);workspace.forget(target);workspace.forget(path(store, handle.id(), ".rows"));return result;
        }
    }
    public static VariantOrder reopen(VariantStore store, Handle handle, Runnable cancellation) throws IOException {
        cancellation.run();var parent = VariantSelection.reopen(store, handle.selection(), cancellation);byte[] expected = metadata(store, handle, cancellation);Path meta = path(store, handle.id(), ".meta"), data = path(store, handle.id(), ".rows");VariantCache.regular(meta);var stamp = VariantSource.Stamp.read(meta);
        if (Files.size(meta) != expected.length) throw new IOException("Variant order metadata length differs.");byte[] actual;try (var input = Files.newInputStream(meta, LinkOption.NOFOLLOW_LINKS)) {actual = input.readNBytes(VariantFilter.MAX_BYTES + 257);}
        if (!MessageDigest.isEqual(actual, expected)) throw new IOException("Variant order metadata checksum or ownership differs.");stamp.check(meta);VariantCache.regular(data);
        if (Files.size(data) != blocks(handle.selection().matches()) * BLOCK) throw new IOException("Variant ordered row length differs.");var result = new VariantOrder(store, parent, handle, expected);
        if (handle.selection().matches() != 0) try (var channel = result.channel(cancellation)) {result.block(channel, 0, cancellation);result.block(channel, blocks(handle.selection().matches()) - 1, cancellation);}
        result.check(cancellation);return result;
    }
    private static long blocks(int matches) {return (matches + (long) ROWS - 1) / ROWS;}
    private void check(Runnable cancellation) throws IOException {if (closed) throw new IOException("Variant order is closed.");cancellation.run();store.checkUnchanged();parent.page(handle.selection().matches(), 0, cancellation);metadataStamp.check(metadata);dataStamp.check(data);}
    private FileChannel channel(Runnable cancellation) throws IOException {check(cancellation);return FileChannel.open(data, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);}
    private int[] block(FileChannel channel, long index, Runnable cancellation) throws IOException {
        cancellation.run();if (index < 0 || index >= blocks(handle.selection().matches())) throw new IOException("Variant ordered page is outside its result.");var bytes = ByteBuffer.allocate(BLOCK);long offset = index * BLOCK;
        while (bytes.hasRemaining()) {if (channel.read(bytes, offset + bytes.position()) < 0) throw new IOException("Truncated variant ordered rows.");cancellation.run();}bytes.flip();int width = (int) Math.min(ROWS, handle.selection().matches() - index * ROWS);
        var digest = VariantStoreMetadata.digest();digest.update(binding);digest.update(bytes.array(), 0, BLOCK - 32);
        if (bytes.getInt() != (int) index || bytes.getInt() != width || !MessageDigest.isEqual(digest.digest(), Arrays.copyOfRange(bytes.array(), BLOCK - 32, BLOCK))) throw new IOException("Variant ordered row checksum or shape differs.");
        int[] rows = new int[width];for (int at = 0; at < ROWS; at++) {int row = bytes.getInt();if (at < width) {if (row < 0 || row >= handle.selection().rows()) throw new IOException("Variant ordered source row is outside its source.");rows[at] = row;}else if (row != 0) throw new IOException("Invalid variant ordered row padding.");}return rows;
    }
    public int[] page(int first, int count, Runnable cancellation) throws IOException {
        if (first < 0 || first > handle.selection().matches() || count < 0 || count > 200) throw new IllegalArgumentException("Variant ordered pages require at most 200 matches within their result.");check(cancellation);int[] rows = new int[Math.min(count, handle.selection().matches() - first)];var unique = new HashSet<Integer>();
        try (var channel = channel(cancellation)) {int previous = -1;int[] block = null;for (int index = 0; index < rows.length; index++) {int ordinal = first + index, wanted = ordinal / ROWS;if (previous != wanted) {block = block(channel, wanted, cancellation);previous = wanted;}int row = block[ordinal % ROWS];if (!unique.add(row)) throw new IOException("Variant ordered page contains a repeated source row.");rows[index] = row;}}
        check(cancellation);return rows;
    }
    public void scan(VariantSelection.RowVisitor visitor, Runnable cancellation) throws IOException {check(cancellation);try (var channel = channel(cancellation)) {for (long index = 0; index < blocks(handle.selection().matches()); index++) for (int row : block(channel, index, cancellation)) {cancellation.run();visitor.row(row);}}check(cancellation);}
    public Handle detach() throws IOException {check(() -> {});closed = true;return handle;}
    @Override public void close() throws IOException {
        if (closed) return;if (!UUID.fromString(store.operationHandle().token()).equals(handle.selection().cache())) throw new IOException("Variant order cleanup belongs to another cache.");
        for (String suffix : List.of(".meta", ".rows")) {Path owned = path(store, handle.id(), suffix);if (Files.exists(owned, LinkOption.NOFOLLOW_LINKS)) {VariantCache.regular(owned);Files.delete(owned);}}closed = true;
    }
    private static void vacant(Path directory, UUID id, Runnable cancellation) throws IOException {
        for (String suffix : List.of(".meta", ".rows")) if (Files.exists(directory.resolve("order-" + id + suffix), LinkOption.NOFOLLOW_LINKS)) throw new IOException("Variant order identity already exists in this cache.");
        int checked = 0;try (var children = Files.newDirectoryStream(directory)) {for (Path child : children) {cancellation.run();if (++checked > 16_384) throw new IOException("Variant cache exceeds its flat file bound.");if (child.getFileName().toString().startsWith("sort-" + id + "-")) throw new IOException("Variant order scratch identity already exists in this cache.");}}
    }
    static void prepareRequest(VariantCache.Handle cache, UUID id) throws IOException {try (var lease = VariantCache.acquire(cache)) {lease.unchangedOwner();vacant(cache.directory(), id, () -> {});}}
    static void reclaimRequest(VariantCache.Handle cache, UUID id, boolean keepResult) throws IOException {
        try (var lease = VariantCache.acquire(cache)) {var files = new ArrayList<Path>();int checked = 0;try (var children = Files.newDirectoryStream(cache.directory())) {for (Path child : children) {if (++checked > 16_384) throw new IOException("Variant cache exceeds its flat cleanup bound.");String name = child.getFileName().toString();if (name.matches("sort-" + id + "-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}\\.tmp") || !keepResult && List.of("order-" + id + ".meta", "order-" + id + ".rows").contains(name)) {VariantCache.regular(child);files.add(child);}}}lease.unchangedOwner();for (Path file : files) Files.delete(file);}
    }
}
