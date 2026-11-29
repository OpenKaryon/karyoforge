package org.openkaryon.karyoforge.biology.variant;

import java.io.*;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.Objects;
import java.util.UUID;

/** A same-directory output owns one new file and never falls back to a non-atomic replacement. */
final class VariantExportFile implements AutoCloseable {
    @FunctionalInterface interface Check {void run() throws IOException;}
    private record Identity(String key, String created) {
        static Identity of(Path path, boolean directory) throws IOException {
            var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (directory ? !attributes.isDirectory() : !attributes.isRegularFile()) throw new IOException("Variant export requires a regular local target and directory.");
            return new Identity(Objects.toString(attributes.fileKey(), ""), attributes.creationTime().toString());
        }
        void check(Path path, boolean directory) throws IOException {if (!equals(of(path, directory))) throw new IOException("Variant export file or directory was replaced.");}
    }
    private final Path directory, target, temporary, witness;private final Identity parent, owned, witnessIdentity;private final VariantSource.Stamp previous;
    private final FileChannel channel;private final MessageDigest digest = VariantStoreMetadata.digest();private final long budget;private final Runnable cancellation;
    private long bytes;private boolean outputClosed, published, closed;private final OutputStream output;
    VariantExportFile(Path target, long budget, Runnable cancellation) throws IOException {
        if (budget < 1) throw new IllegalArgumentException("Variant export requires a positive byte budget.");this.budget = budget;this.cancellation = cancellation;cancellation.run();
        target = target.toAbsolutePath().normalize();if (target.getFileName() == null) throw new IOException("Select a variant export filename.");
        directory = target.getParent().toRealPath();parent = Identity.of(directory, true);this.target = directory.resolve(target.getFileName());
        if (Files.exists(this.target, LinkOption.NOFOLLOW_LINKS)) {Identity.of(this.target, false);previous = VariantSource.Stamp.read(this.target);}else previous = null;
        temporary = directory.resolve(".karyoforge-export-" + UUID.randomUUID() + ".tmp");
        channel = FileChannel.open(temporary, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        Identity identity;
        try {identity = Identity.of(temporary, false);} catch (IOException failure) {channel.close();throw failure;}owned = identity;
        // Windows file keys can be absent and creation times can be tunneled. A private
        // hard-link witness lets the standard provider compare the actual file identities.
        witness = temporary.resolveSibling(temporary.getFileName()+".guard");
        try {Files.createLink(witness, temporary);witnessIdentity = Identity.of(witness, false);}
        catch (IOException | UnsupportedOperationException failure) {channel.close();owned.check(temporary, false);Files.delete(temporary);throw new IOException("Variant export requires local hard-link support for safe temporary-file ownership.", failure);}
        var stream = Channels.newOutputStream(channel);
        output = new OutputStream() {
            @Override public void write(int value) throws IOException {write(new byte[]{(byte) value}, 0, 1);}
            @Override public void write(byte[] values, int offset, int count) throws IOException {
                Objects.checkFromIndexSize(offset, count, values.length);if (outputClosed) throw new IOException("Variant export output is closed.");
                while (count != 0) {cancellation.run();int size = Math.min(count, 64 * 1024);if (size > VariantExportFile.this.budget - bytes) throw new IOException("Variant export exceeds its byte budget.");stream.write(values, offset, size);digest.update(values, offset, size);bytes += size;offset += size;count -= size;}
            }
            @Override public void flush() throws IOException {if (!outputClosed) stream.flush();}
            @Override public void close() throws IOException {if (outputClosed) return;try {channel.force(true);} finally {outputClosed = true;channel.close();}}
        };
    }
    OutputStream output() {return output;}
    VariantExport.Result publish(int rows, Check check) throws IOException {
        if (closed || published || !outputClosed) throw new IOException("Variant export output must be complete before publication.");cancellation.run();check.run();parent.check(directory, true);checkOwned();
        if (Files.size(temporary) != bytes) throw new IOException("Variant export output length changed.");byte[] expected = digest.digest();var actual = VariantStoreMetadata.digest();
        try (var input = Files.newInputStream(temporary, LinkOption.NOFOLLOW_LINKS)) {byte[] buffer = new byte[64 * 1024];int count;while ((count = input.read(buffer)) != -1) {cancellation.run();actual.update(buffer, 0, count);}}
        if (!MessageDigest.isEqual(expected, actual.digest())) throw new IOException("Variant export output checksum changed.");
        cancellation.run();check.run();parent.check(directory, true);checkOwned();
        if (previous == null) {if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Variant export target appeared while writing.");}
        else {Identity.of(target, false);previous.check(target);}
        try {Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);}catch (AtomicMoveNotSupportedException unsupported) {throw new IOException("The selected filesystem cannot atomically publish variant exports.", unsupported);}
        published = true;return new VariantExport.Result(rows, bytes, java.util.HexFormat.of().formatHex(expected));
    }
    private void checkOwned() throws IOException {owned.check(temporary, false);witnessIdentity.check(witness, false);if (!Files.isSameFile(temporary, witness)) throw new IOException("Variant export temporary was replaced.");}
    @Override public void close() throws IOException {
        if (closed) return;closed = true;
        try {output.close();} finally {
            channel.close();parent.check(directory, true);
            try {if (!published && Files.exists(temporary, LinkOption.NOFOLLOW_LINKS)) {checkOwned();Files.delete(temporary);}}
            finally {witnessIdentity.check(witness, false);Files.delete(witness);}
        }
    }
}
