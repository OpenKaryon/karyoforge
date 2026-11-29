package org.openkaryon.karyoforge.biology.variant;

import java.io.*;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.UUID;

/** An owned worker writes only this request's cache file; the parent publishes the user target. */
final class VariantExportArtifact {
    private VariantExportArtifact() {}
    static String name(UUID request) {return "export-" + request + ".data";}
    static void prepare(VariantCache.Handle cache, UUID request) throws IOException {
        try (var lease = VariantCache.acquire(cache)) {if (Files.exists(lease.path(name(request)), LinkOption.NOFOLLOW_LINKS)) throw new IOException("Variant export request identity already exists.");}
    }
    static void reclaim(VariantCache.Handle cache, UUID request) throws IOException {
        try (var lease = VariantCache.acquire(cache)) {Path path = lease.path(name(request));if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {VariantCache.regular(path);lease.unchangedOwner();Files.delete(path);}}
    }
    static VariantExport.Result write(VariantStore store, VariantWire.Request request, Runnable cancellation) throws IOException {
        var selection = VariantSelection.reopen(store, request.selection(), cancellation);VariantOrder order = null;
        try {
            if (request.order() != null) order = VariantOrder.reopen(store, request.order(), cancellation);
            try (var output = new Output(store.operationFile(name(request.context().request())), request.writeBudget(), cancellation)) {
                if (request.context().operation() == VariantWire.Operation.EXPORT_TSV) VariantExport.writeTsv(store, selection, order, request.columns(), output, cancellation);
                else VariantExport.writeVcf(store, selection, output, request.context().operation() == VariantWire.Operation.EXPORT_BGZF, cancellation);
                cancellation.run();store.checkUnchanged();return new VariantExport.Result(selection.handle().matches(), output.bytes, java.util.HexFormat.of().formatHex(output.digest.digest()));
            }
        } finally {if (order != null) order.detach();selection.detach();}
    }
    static VariantExport.Result publish(VariantCache.Handle cache, UUID request, VariantExport.Result expected, VariantExportFile file, VariantExportFile.Check check, Runnable cancellation) throws IOException {
        try (var lease = VariantCache.acquire(cache)) {
            Path path = lease.path(name(request));VariantCache.regular(path);var stamp = VariantSource.Stamp.read(path);
            if (stamp.size() != expected.bytes()) throw new IOException("Variant export artifact length differs from its reply.");
            var digest = VariantStoreMetadata.digest();long bytes = 0;
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS);var output = file.output()) {
                byte[] buffer = new byte[64 * 1024];int count;
                while ((count = input.read(buffer)) != -1) {cancellation.run();if (count > expected.bytes() - bytes) throw new IOException("Variant export artifact grew beyond its reply.");output.write(buffer, 0, count);digest.update(buffer, 0, count);bytes += count;}
            }
            if (bytes != expected.bytes() || !MessageDigest.isEqual(digest.digest(), java.util.HexFormat.of().parseHex(expected.sha256()))) throw new IOException("Variant export artifact checksum differs from its reply.");
            cancellation.run();stamp.check(path);lease.unchangedOwner();check.run();return file.publish(expected.rows(), () -> {check.run();stamp.check(path);lease.unchangedOwner();});
        }
    }
    private static final class Output extends OutputStream {
        final MessageDigest digest = VariantStoreMetadata.digest();final FileChannel channel;final OutputStream stream;final long budget;final Runnable cancellation;long bytes;boolean closed;
        Output(Path path, long budget, Runnable cancellation) throws IOException {this.budget = budget;this.cancellation = cancellation;channel = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);stream = Channels.newOutputStream(channel);}
        @Override public void write(int value) throws IOException {write(new byte[]{(byte) value}, 0, 1);}
        @Override public void write(byte[] values, int offset, int count) throws IOException {
            java.util.Objects.checkFromIndexSize(offset, count, values.length);if (closed) throw new IOException("Variant export artifact output is closed.");
            while (count != 0) {cancellation.run();int size = Math.min(count, 64 * 1024);if (size > budget - bytes) throw new IOException("Variant export exceeds its byte budget.");stream.write(values, offset, size);digest.update(values, offset, size);bytes += size;offset += size;count -= size;}
        }
        @Override public void close() throws IOException {if (closed) return;closed = true;try {channel.force(true);}finally {channel.close();}}
    }
}
