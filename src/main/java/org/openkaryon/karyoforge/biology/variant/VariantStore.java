package org.openkaryon.karyoforge.biology.variant;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Owned per-column cache with bounded retained memory and source-backed complete rows. */
public final class VariantStore implements AutoCloseable {
    public record Limits(long cacheBytes, int dictionaryBytes, int dictionaryEntries, int bufferBytes, int channels) {
        public Limits {
            if (cacheBytes < 1 || dictionaryBytes < 1 || dictionaryBytes > 64 * 1024 * 1024 || dictionaryEntries < 1 || dictionaryEntries > 100_000 || bufferBytes < 8 || bufferBytes > 16 * 1024 * 1024 || channels < 1 || channels > 64) throw new IllegalArgumentException("Invalid variant cache limits.");
        }
        public static Limits available(Path root) throws IOException {
            Files.createDirectories(root);long bytes = Files.getFileStore(root).getUsableSpace() - 256L * 1024 * 1024;if (bytes < 1) throw new IOException("Variant import requires 256 MiB of reserved free space.");return new Limits(bytes, 8 * 1024 * 1024, 100_000, 4 * 1024 * 1024, 32);
        }
    }
    public interface Progress {void update(double fraction, long variants);}
    public interface NumberVisitor {void value(int row, double value) throws IOException;}
    public interface CodeVisitor {void value(int row, int code) throws IOException;}
    private final Path original, data;
    private final VariantCache.Lease lease;
    private final VariantStoreMetadata.Data metadata;
    private final VariantSchema schema;
    private final Map<Path, VariantSource.Stamp> snapshots = new HashMap<>();
    private final List<List<String>> dictionaries = new ArrayList<>();
    private final FileChannel offsets;
    private boolean closed;
    private VariantStore(Path original, VariantCache.Lease lease, VariantStoreMetadata.Data metadata, Runnable cancellation) throws IOException {
        this.original = original;this.lease = lease;this.metadata = metadata;data = metadata.mode() == 2 ? lease.path("source.vcf") : original;schema = metadata.schema();
        checkInputs();capture(lease.path("schema"), -1);capture(lease.path("offsets"), 16L * rows());long retained = 0;
        for (int column = 0; column < schema.columns().size(); column++) {
            cancellation.run();int count = metadata.statistics().dictionaries()[column];
            if (schema.columns().get(column).kind() == VariantSchema.Kind.NUMBER) capture(lease.path(column + ".num"), 8L * rows());
            if (count < 0) {dictionaries.add(null);continue;}
            Path codes = lease.path(column + ".txt"), path = lease.path(column + ".dict");capture(codes, 4L * rows());capture(path, -1);
            if (Files.size(path) > metadata.dictionaryBytes()) throw new IOException("Variant dictionary exceeds its shared budget.");
            var values = new ArrayList<String>();var distinct = new java.util.HashSet<String>();var digest = VariantStoreMetadata.digest();
            try (var checked = new DigestInputStream(new BufferedInputStream(Files.newInputStream(path), 8192), digest);var input = new DataInputStream(checked)) {
                for (int index = 0; index < count; index++) {
                    cancellation.run();String value = VariantStoreMetadata.string(input, Math.min(VariantRecord.MAX_BYTES, metadata.dictionaryBytes()));retained += VariantColumns.cost(value);
                    if (retained > metadata.dictionaryBytes() || VariantValues.missing(value) || !distinct.add(value)) throw new IOException("Invalid or oversized variant dictionaries.");values.add(value);
                }
                if (input.read() != -1 || !MessageDigest.isEqual(digest.digest(), metadata.statistics().dictionaryHashes()[column])) throw new IOException("Variant dictionary checksum or length differs.");
            }
            snapshots.get(path).check(path);dictionaries.add(List.copyOf(values));
        }
        offsets = FileChannel.open(lease.path("offsets"), StandardOpenOption.READ, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        try {checkInputs();} catch (IOException | RuntimeException failure) {offsets.close();throw failure;}
    }
    public static VariantStore open(Path source, Path root, Progress progress, Runnable cancellation) throws IOException {return open(source, root, Limits.available(root), progress, cancellation);}
    public static VariantStore open(Path source, Path root, Limits limits, Progress progress, Runnable cancellation) throws IOException {
        cancellation.run();VariantCache.sweep(root, java.time.Duration.ofDays(1), cancellation);var handle = VariantCache.create(root);return importInto(source, handle, limits, progress, cancellation);
    }
    /** Import into a parent-created handle so a separate owned worker can share the creator's lifetime. */
    public static VariantStore importInto(Path source, VariantCache.Handle handle, Limits limits, Progress progress, Runnable cancellation) throws IOException {
        source = source.toAbsolutePath().normalize();var lease = VariantCache.acquire(handle);boolean success = false;
        try {
            cancellation.run();if (source.toString().getBytes(StandardCharsets.UTF_8).length > 65_536) throw new IOException("Variant source path exceeds 64 KiB of UTF-8.");var original = VariantSource.Stamp.read(source);var budget = new VariantColumns.Budget(limits.cacheBytes());int mode = 0;Path data = source;
            if (VariantSource.gzip(source)) {
                if (VariantSource.bgzf(source)) mode = 1;
                else {
                    mode = 2;data = lease.path("source.vcf");
                    try (var raw = Files.newInputStream(source);var input = new GZIPInputStream(raw, 64 * 1024);var output = new BufferedOutputStream(Files.newOutputStream(data, StandardOpenOption.CREATE_NEW), 64 * 1024)) {
                        byte[] buffer = new byte[64 * 1024];int count;while ((count = input.read(buffer)) >= 0) {cancellation.run();budget.add(count);output.write(buffer, 0, count);}
                    }
                    original.check(source);
                }
            }
            var dataStamp = VariantSource.Stamp.read(data);VariantStoreMetadata.Data metadata;
            try (var input = new VariantSource(data, mode == 1, 0, cancellation)) {
                var lines = new ArrayList<String>();long bytes = 0;
                while (true) {
                    var line = input.next(VariantHeader.MAX_BYTES);if (line == null) throw new IOException("VCF has no column header.");bytes += line.bytes() + 1L;
                    if (bytes > VariantHeader.MAX_BYTES || lines.size() == 100_000) throw new IOException("VCF header exceeds its bounded metadata limits.");
                    if (line.text().isEmpty()) continue;if (!line.text().startsWith("#")) throw new IOException("VCF data appeared before its column header.");lines.add(line.text());if (line.text().startsWith("#CHROM\t")) break;
                }
                var header = VariantHeader.parse(lines);var inference = VariantSchema.inference(header);Path spool = lease.path("spool");int rows = 0;
                try (var output = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(spool, StandardOpenOption.CREATE_NEW), 64 * 1024))) {
                    while (inference.rows() < VariantSchema.SNIFF_ROWS) {
                        var line = input.next(VariantRecord.MAX_BYTES);if (line == null) break;if (line.text().isEmpty()) continue;
                        inference.accept(line.text(), cancellation);byte[] encoded = line.text().getBytes(StandardCharsets.UTF_8);budget.add(16L + encoded.length);output.writeLong(line.offset());output.writeInt(line.bytes());output.writeInt(line.checksum());output.write(encoded);progress.update(input.fraction(), inference.rows());
                    }
                }
                var schema = inference.finish();VariantColumns.Statistics statistics;
                try (var writer = new VariantColumns(lease, schema, limits, budget);
                     var prefix = new DataInputStream(new BufferedInputStream(Files.newInputStream(spool), 64 * 1024))) {
                    for (int index = 0; index < inference.rows(); index++) {
                        cancellation.run();long position = prefix.readLong();int length = VariantStoreMetadata.count(prefix, VariantRecord.MAX_BYTES), checksum = prefix.readInt();byte[] encoded = prefix.readNBytes(length);if (encoded.length != length) throw new IOException("Truncated owned variant spool.");
                        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(encoded)).toString();writer.add(text, position, length, checksum, cancellation);rows++;
                    }
                    if (prefix.read() != -1) throw new IOException("Unexpected owned variant spool content.");
                    while (true) {
                        var line = input.next(VariantRecord.MAX_BYTES);if (line == null) break;if (line.text().isEmpty()) continue;
                        if (rows == Integer.MAX_VALUE) throw new IOException("Variant cache exceeds its supported row index range.");writer.add(line.text(), line.offset(), line.bytes(), line.checksum(), cancellation);rows++;if ((rows & 1023) == 0) progress.update(input.fraction(), rows);
                    }
                    statistics = writer.finish(rows, cancellation);
                }
                Files.delete(spool);original.check(source);dataStamp.check(data);cancellation.run();
                metadata = new VariantStoreMetadata.Data(source.toString(), original, dataStamp, mode, rows, header, inference.state(), statistics, limits.dictionaryBytes(), limits.dictionaryEntries(), budget.written());
                VariantStoreMetadata.write(lease, metadata, budget);progress.update(1, rows);
            }
            var store = new VariantStore(source, lease, metadata, cancellation);success = true;return store;
        } finally {if (!success) try {lease.delete();} finally {lease.close();}}
    }
    public static VariantStore reopen(Path source, VariantCache.Handle handle, Runnable cancellation) throws IOException {
        cancellation.run();var lease = VariantCache.acquire(handle);boolean success = false;
        try {var metadata = VariantStoreMetadata.read(lease, source, cancellation);var store = new VariantStore(source.toAbsolutePath().normalize(), lease, metadata, cancellation);success = true;return store;}
        finally {if (!success) lease.close();}
    }
    private void capture(Path path, long expected) throws IOException {var attributes = VariantCache.regular(path);if (expected >= 0 && attributes.size() != expected) throw new IOException("Variant cache column/offset length differs.");snapshots.put(path, VariantSource.Stamp.read(path));}
    private void checkInputs() throws IOException {
        if (closed) throw new IOException("Variant store is closed.");lease.unchangedOwner();metadata.originalStamp().check(original);metadata.dataStamp().check(data);
        for (String name : List.of("schema", "offsets")) {Path path = lease.path(name);var stamp = snapshots.get(path);if (stamp != null) stamp.check(path);}
    }
    Path operationFile(String name) throws IOException {return lease.path(name);}
    VariantCache.Handle operationHandle() throws IOException {lease.unchangedOwner();return lease.handle();}
    public void checkUnchanged() throws IOException {checkInputs();}
    public VariantSchema schema() {return schema;}
    public int rows() {return metadata.rows();}
    public long present(int column) {return metadata.statistics().present()[column];}
    public boolean decompressed() {return metadata.mode() == 2;}
    public boolean indexed(int column) {return schema.columns().get(column).kind() == VariantSchema.Kind.NUMBER || metadata.statistics().dictionaries()[column] >= 0;}
    public long writtenBytes() throws IOException {return metadata.writtenBytes() + Files.size(lease.path("schema"));}
    public List<String> dictionary(int column) throws IOException {checkInputs();if (dictionaries.get(column) != null) {Path path = lease.path(column + ".dict");snapshots.get(path).check(path);}return dictionaries.get(column);}
    public synchronized String line(int row, Runnable cancellation) throws IOException {
        checkInputs();if (row < 0 || row >= rows()) throw new IndexOutOfBoundsException(row);cancellation.run();var buffer = ByteBuffer.allocate(16);long position = (long) row * 16;
        while (buffer.hasRemaining()) {int count = offsets.read(buffer, position + buffer.position());if (count < 0) throw new IOException("Truncated variant row offsets.");}
        buffer.flip();long cursor = buffer.getLong();int length = buffer.getInt(), checksum = buffer.getInt();if (cursor < 0 || length < 0 || length > VariantRecord.MAX_BYTES) throw new IOException("Invalid variant row cursor.");
        String result;
        try (var source = new VariantSource(data, metadata.mode() == 1, cursor, cancellation)) {
            var line = source.next(VariantRecord.MAX_BYTES);if (line == null || line.bytes() != length || line.checksum() != checksum) throw new IOException("Variant source row differs from its retained cursor/checksum.");result = line.text();
        }
        cancellation.run();checkInputs();return result;
    }
    public VariantSchema.Row row(int row, Runnable cancellation) throws IOException {var result = schema.parse(line(row, cancellation), cancellation);cancellation.run();checkInputs();return result;}
    @FunctionalInterface interface LineVisitor {void line(int row, String text) throws IOException;}
    /** One sequential source/cursor pass for complete exports, independent of display clipping. */
    void scanLines(LineVisitor visitor, Runnable cancellation) throws IOException {
        checkInputs();cancellation.run();Path cursors = lease.path("offsets");snapshots.get(cursors).check(cursors);
        try (var source = new VariantSource(data, metadata.mode() == 1, 0, cancellation);
             var positions = new DataInputStream(new BufferedInputStream(Files.newInputStream(cursors, java.nio.file.LinkOption.NOFOLLOW_LINKS), 64 * 1024))) {
            for (String expected : metadata.header().lines()) {
                VariantSource.Line line;do {line = source.next(VariantHeader.MAX_BYTES);}while (line != null && line.text().isEmpty());
                if (line == null || !line.text().equals(expected)) throw new IOException("Variant source header differs from its retained header.");
            }
            int row = 0;VariantSource.Line line;
            while ((line = source.next(VariantRecord.MAX_BYTES)) != null) {
                if (line.text().isEmpty()) continue;
                if (row >= rows() || positions.readLong() != line.offset() || positions.readInt() != line.bytes() || positions.readInt() != line.checksum()) throw new IOException("Variant source row differs from its retained cursor/checksum.");
                visitor.line(row++, line.text());
            }
            if (row != rows() || positions.read() != -1) throw new IOException("Variant source/cursor row count differs.");
        }
        cancellation.run();snapshots.get(cursors).check(cursors);checkInputs();
    }
    void checkExportTarget(Path target) throws IOException {
        checkInputs();target = target.toAbsolutePath().normalize();if (target.getParent() == null) throw new IOException("Select a variant export filename.");
        Path resolved = target.getParent().toRealPath().resolve(target.getFileName());
        if (resolved.startsWith(lease.handle().directory().toRealPath()) || resolved.equals(original.toRealPath()) || resolved.equals(data.toRealPath()) || Files.exists(resolved) && (Files.isSameFile(resolved, original) || Files.isSameFile(resolved, data))) throw new IOException("Export variants outside the original source and its owned cache.");
    }
    public String value(int row, int column, Runnable cancellation) throws IOException {String result = schema.value(line(row, cancellation), column, cancellation);cancellation.run();checkInputs();return result;}
    public void numbers(int column, NumberVisitor visitor, Runnable cancellation) throws IOException {
        if (schema.columns().get(column).kind() != VariantSchema.Kind.NUMBER) throw new IOException("The selected variant column is not numeric.");scan(column, true, (row, bits) -> visitor.value(row, Double.longBitsToDouble(bits)), cancellation);
    }
    public void codes(int column, CodeVisitor visitor, Runnable cancellation) throws IOException {
        if (metadata.statistics().dictionaries()[column] < 0) throw new IOException("This variant column uses source-row fallback.");
        scan(column, false, (row, bits) -> {int code = (int) bits;if (code < -1 || code >= metadata.statistics().dictionaries()[column]) throw new IOException("Variant dictionary code is outside its dictionary.");visitor.value(row, code);}, cancellation);
    }
    private interface Cell {void value(int row, long bits) throws IOException;}
    private void scan(int column, boolean numeric, Cell visitor, Runnable cancellation) throws IOException {
        checkInputs();Path path = lease.path(column + (numeric ? ".num" : ".txt"));snapshots.get(path).check(path);var digest = VariantStoreMetadata.digest();
        try (var checked = new DigestInputStream(new BufferedInputStream(Files.newInputStream(path), 64 * 1024), digest);var input = new DataInputStream(checked)) {
            for (int row = 0; row < rows(); row++) {if ((row & 1023) == 0) cancellation.run();visitor.value(row, numeric ? input.readLong() : input.readInt());}
            byte[] expected = numeric ? metadata.statistics().numberHashes()[column] : metadata.statistics().codeHashes()[column];if (input.read() != -1 || !MessageDigest.isEqual(digest.digest(), expected)) throw new IOException("Variant column checksum or length differs.");
        }
        cancellation.run();snapshots.get(path).check(path);checkInputs();
    }
    public synchronized VariantCache.Handle detach() throws IOException {if (closed) throw new IOException("Variant store is closed.");closed = true;try {offsets.close();} finally {lease.close();}return lease.handle();}
    @Override public synchronized void close() throws IOException {if (closed) return;closed = true;try {offsets.close();} finally {try {lease.delete();} finally {lease.close();}}}
}
