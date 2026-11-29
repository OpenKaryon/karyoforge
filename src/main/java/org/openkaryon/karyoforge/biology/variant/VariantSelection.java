package org.openkaryon.karyoforge.biology.variant;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.UUID;

/** A retained, source-ordered selection uses bounded ranked blocks, never a whole-result row array. */
public final class VariantSelection implements AutoCloseable {
    public record Handle(UUID cache, UUID id, int rows, int matches, String expression) {
        public Handle {
            java.util.Objects.requireNonNull(cache);java.util.Objects.requireNonNull(id);
            if (rows < 0 || matches < 0 || matches > rows || expression == null) throw new IllegalArgumentException("Invalid variant selection handle.");
            try {VariantFilter.parse(expression);}catch (VariantFilter.SyntaxError invalid) {throw new IllegalArgumentException("Invalid variant selection expression.", invalid);}
        }
    }
    @FunctionalInterface public interface RowVisitor {void row(int sourceRow) throws IOException;}
    private final VariantStore store;private final VariantMasks.Context context;private final Handle handle;private final Path metadata;private final VariantSource.Stamp metadataStamp;private final VariantMasks.Mask mask;private boolean closed;
    private VariantSelection(VariantStore store, VariantMasks.Context context, Handle handle, Path metadata, VariantMasks.Mask mask) throws IOException {this.store = store;this.context = context;this.handle = handle;this.metadata = metadata;metadataStamp = VariantSource.Stamp.read(metadata);this.mask = mask;}
    public Handle handle() {return handle;}
    private static Path path(VariantStore store, UUID id, String suffix) throws IOException {return store.operationFile("filter-" + id + suffix);}
    static void prepareRequest(VariantCache.Handle cache, UUID id) throws IOException {
        try (var lease = VariantCache.acquire(cache)) {
            for (String suffix : java.util.List.of(".tmp", ".bits", ".meta")) if (Files.exists(lease.path("filter-" + id + suffix), LinkOption.NOFOLLOW_LINKS)) throw new IOException("Variant filter request identity already exists in this cache.");
        }
    }
    /** Only after the owned worker exits, under the session operation gate and cache lock. */
    static void reclaimRequest(VariantCache.Handle cache, UUID id, boolean keepResult) throws IOException {
        try (var lease = VariantCache.acquire(cache)) {
            var files = new java.util.ArrayList<Path>();int checked = 0;
            try (var children = Files.newDirectoryStream(cache.directory())) {
                for (Path child : children) {
                    if (++checked > 16_384) throw new IOException("Variant cache exceeds its flat cleanup bound.");String name = child.getFileName().toString();
                    if (name.matches("filter-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}\\.tmp") || !keepResult && java.util.List.of("filter-" + id + ".meta", "filter-" + id + ".bits").contains(name)) {VariantCache.regular(child);files.add(child);}
                }
            }
            lease.unchangedOwner();for (Path file : files) Files.delete(file);
        }
    }
    static VariantSelection retain(VariantMasks.Workspace workspace, VariantMasks.Mask result, String expression, UUID identity) throws IOException {
        if (result.path() == null || identity != null && !identity.equals(result.id())) {
            var previous = result;
            try (var cursor = workspace.cursor(previous);var writer = identity == null ? workspace.writer() : workspace.writer(identity)) {
                for (int row = 0; row < workspace.context.rows(); row++) writer.add(cursor.next());cursor.finish();result = writer.finish();
            }
            workspace.release(previous);
        }
        workspace.cancellation.run();workspace.store.checkUnchanged();Path target = workspace.path(result.id(), ".bits"), meta = workspace.path(result.id(), ".meta");
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) || Files.exists(meta, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Variant result identity already exists.");
        Files.move(result.path(), target);workspace.forget(result.path());workspace.track(target);
        var handle = new Handle(workspace.context.cache(), result.id(), result.rows(), result.matches(), expression);byte[] bytes = metadata(handle, workspace.context);workspace.budget.add(bytes.length);
        // Track only files this operation actually created. A pre-existing neighbor is never cleanup input.
        try (var output = Files.newOutputStream(meta, StandardOpenOption.CREATE_NEW, LinkOption.NOFOLLOW_LINKS)) {workspace.track(meta);output.write(bytes);}
        workspace.cancellation.run();workspace.store.checkUnchanged();var selection = reopen(workspace.store, handle, workspace.cancellation);workspace.forget(target);workspace.forget(meta);return selection;
    }
    private static byte[] metadata(Handle handle, VariantMasks.Context context) throws IOException {
        var bytes = new ByteArrayOutputStream();var output = new DataOutputStream(bytes);output.writeInt(0x4b46534c);output.writeInt(1);uuid(output, handle.cache());uuid(output, handle.id());output.writeInt(handle.rows());output.writeInt(handle.matches());output.write(context.schema());VariantStoreMetadata.string(output, handle.expression());output.flush();byte[] content = bytes.toByteArray();output.write(VariantStoreMetadata.digest().digest(content));output.flush();return bytes.toByteArray();
    }
    private static void uuid(DataOutputStream output, UUID value) throws IOException {output.writeLong(value.getMostSignificantBits());output.writeLong(value.getLeastSignificantBits());}
    private static UUID uuid(DataInputStream input) throws IOException {return new UUID(input.readLong(), input.readLong());}
    public static VariantSelection reopen(VariantStore store, Handle handle, Runnable cancellation) throws IOException {
        cancellation.run();var context = VariantMasks.context(store, cancellation);
        if (!context.cache().equals(handle.cache()) || context.rows() != handle.rows()) throw new IOException("Variant selection belongs to another source cache.");
        Path path = path(store, handle.id(), ".meta");VariantCache.regular(path);var before = VariantSource.Stamp.read(path);
        if (Files.size(path) < 116 || Files.size(path) > VariantFilter.MAX_BYTES + 116) throw new IOException("Invalid variant selection metadata size.");byte[] bytes;
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {bytes = input.readNBytes(VariantFilter.MAX_BYTES + 117);}
        if (bytes.length < 116 || bytes.length > VariantFilter.MAX_BYTES + 116) throw new IOException("Variant selection metadata exceeded its bounded read.");before.check(path);
        byte[] content = java.util.Arrays.copyOf(bytes, bytes.length - 32), digest = java.util.Arrays.copyOfRange(bytes, bytes.length - 32, bytes.length);
        if (!MessageDigest.isEqual(VariantStoreMetadata.digest().digest(content), digest)) throw new IOException("Variant selection metadata checksum differs.");
        try (var input = new DataInputStream(new ByteArrayInputStream(content))) {
            if (input.readInt() != 0x4b46534c || input.readInt() != 1 || !uuid(input).equals(handle.cache()) || !uuid(input).equals(handle.id()) || input.readInt() != handle.rows() || input.readInt() != handle.matches() || !MessageDigest.isEqual(input.readNBytes(32), context.schema()) || !VariantStoreMetadata.string(input, VariantFilter.MAX_BYTES).equals(handle.expression()) || input.read() != -1) throw new IOException("Variant selection metadata differs from its source/handle.");
        }
        Path data = path(store, handle.id(), ".bits");VariantCache.regular(data);if (Files.size(data) != VariantMasks.blocks(handle.rows()) * VariantMasks.BLOCK) throw new IOException("Variant selection data length differs.");var mask = new VariantMasks.Mask(handle.id(), data, handle.rows(), handle.matches(), false, VariantSource.Stamp.read(data));
        var selection = new VariantSelection(store, context, handle, path, mask);
        if (handle.rows() > 0) try (var channel = selection.channel()) {
            var first = VariantMasks.block(channel, context, mask, 0, cancellation);var last = VariantMasks.block(channel, context, mask, (int) VariantMasks.blocks(handle.rows()) - 1, cancellation);
            if (first.prefix() != 0 || (long) last.prefix() + last.count() != handle.matches()) throw new IOException("Variant selection endpoint ranks differ.");
        }
        before.check(path);selection.check();cancellation.run();return selection;
    }
    private void check() throws IOException {if (closed) throw new IOException("Variant selection is closed.");store.checkUnchanged();metadataStamp.check(metadata);mask.stamp().check(mask.path());}
    private FileChannel channel() throws IOException {check();return FileChannel.open(mask.path(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);}
    /** Match ordinals are distinct from source row indexes; only the requested bounded page is returned. */
    public int[] page(int first, int count, Runnable cancellation) throws IOException {
        if (first < 0 || first > handle.matches() || count < 0 || count > 200) throw new IllegalArgumentException("Variant selection pages require at most 200 matches within their result.");check();cancellation.run();int size = Math.min(count, handle.matches() - first);int[] rows = new int[size];
        try (var channel = channel()) {
            VariantMasks.Block current = null;int blockIndex = -1, lastBit = -1, ordinal = -1;
            for (int out = 0; out < size; out++) {
                int wanted = first + out;
                if (current == null || wanted >= current.prefix() + current.count()) {
                    int low = 0, high = (int) VariantMasks.blocks(handle.rows());
                    while (low < high) {int middle = low + (high - low) / 2;var block = VariantMasks.block(channel, context, mask, middle, cancellation);if ((long) block.prefix() + block.count() <= wanted) low = middle + 1;else high = middle;}
                    if (low == VariantMasks.blocks(handle.rows())) throw new IOException("Variant selection has no block for a retained match.");blockIndex = low;current = VariantMasks.block(channel, context, mask, low, cancellation);if (wanted < current.prefix()) throw new IOException("Variant selection ranks have a gap.");lastBit = -1;ordinal = current.prefix() - 1;
                }
                while (ordinal < wanted) {do {lastBit++;} while (lastBit < VariantMasks.width(context, blockIndex) && !current.bit(lastBit));if (lastBit == VariantMasks.width(context, blockIndex)) throw new IOException("Variant selection block has fewer matches than its rank.");ordinal++;}
                rows[out] = blockIndex * VariantMasks.BITS + lastBit;
            }
        }cancellation.run();check();return rows;
    }
    VariantMasks.Cursor cursor(Runnable cancellation) throws IOException {check();return new VariantMasks.Cursor(context, mask, cancellation);}
    void checkUnchanged() throws IOException {check();}
    public void scan(RowVisitor visitor, Runnable cancellation) throws IOException {
        check();try (var cursor = new VariantMasks.Cursor(context, mask, cancellation)) {for (int row = 0; row < handle.rows(); row++) if (cursor.next()) visitor.row(row);cursor.finish();}cancellation.run();check();
    }
    /** Release this operation's view while retaining files for a later owned worker. */
    public Handle detach() throws IOException {check();closed = true;return handle;}
    @Override public void close() throws IOException {if (closed) return;if (!UUID.fromString(store.operationHandle().token()).equals(handle.cache())) throw new IOException("Variant selection cleanup belongs to another cache.");for (String suffix : java.util.List.of(".meta", ".bits")) {Path owned = path(store, handle.id(), suffix);if (Files.exists(owned, LinkOption.NOFOLLOW_LINKS)) {VariantCache.regular(owned);Files.delete(owned);}}closed = true;}
}
