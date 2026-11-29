package org.openkaryon.karyoforge.biology.variant;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;

/** Bounded, checksum-protected metadata restores a schema from counters, never from serialized code. */
final class VariantStoreMetadata {
    static final int MAX_BYTES = 8 * 1024 * 1024;
    record Data(String original, VariantSource.Stamp originalStamp, VariantSource.Stamp dataStamp, int mode, int rows,
                VariantHeader header, VariantSchema.InferenceState inference, VariantColumns.Statistics statistics,
                int dictionaryBytes, int dictionaryEntries, long writtenBytes) {
        VariantSchema schema() throws IOException {
            var schema = VariantSchema.restore(header, inference).finish();
            if (schema.columns().size() != statistics.kinds().length) throw new IOException("Variant schema and stored column count differ.");
            for (int index = 0; index < statistics.kinds().length; index++) if (!schema.undecided(index) && schema.columns().get(index).kind() != statistics.kinds()[index]) throw new IOException("A fixed variant column kind changed in the cache.");
            return schema.resolved(statistics.kinds());
        }
    }
    private VariantStoreMetadata() {}
    static MessageDigest digest() {try {return MessageDigest.getInstance("SHA-256");} catch (java.security.NoSuchAlgorithmException impossible) {throw new IllegalStateException(impossible);}}
    private static final class Counted extends FilterOutputStream {
        private final VariantColumns.Budget budget;private int count;
        Counted(OutputStream output, VariantColumns.Budget budget) {super(output);this.budget = budget;}
        @Override public void write(int value) throws IOException {byte[] bytes = {(byte) value};write(bytes, 0, 1);}
        @Override public void write(byte[] bytes, int offset, int length) throws IOException {
            if (length > MAX_BYTES - count) throw new IOException("Variant metadata exceeds 8 MiB.");budget.add(length);out.write(bytes, offset, length);count += length;
        }
    }
    static void write(VariantCache.Lease lease, Data data, VariantColumns.Budget budget) throws IOException {
        Path pending = lease.path("schema.pending"), target = lease.path("schema");var digest = digest();
        try (var file = new Counted(Files.newOutputStream(pending, StandardOpenOption.CREATE_NEW), budget);
             var checked = new DigestOutputStream(file, digest);var output = new DataOutputStream(new BufferedOutputStream(checked, 8192))) {
            output.writeInt(0x4b465653);output.writeInt(1);string(output, data.original());stamp(output, data.originalStamp());stamp(output, data.dataStamp());
            output.writeInt(data.mode());output.writeInt(data.rows());output.writeInt(data.dictionaryBytes());output.writeInt(data.dictionaryEntries());output.writeLong(data.writtenBytes());
            output.writeInt(data.header().lines().size());for (String line : data.header().lines()) string(output, line);
            output.writeInt(data.inference().rows());long[] present = data.inference().present(), numbers = data.inference().numbers(), scores = data.inference().scores();output.writeInt(present.length);
            for (int index = 0; index < present.length; index++) {output.writeLong(present[index]);output.writeLong(numbers[index]);output.writeLong(scores[index]);}
            var stats = data.statistics();output.writeInt(stats.kinds().length);
            for (int index = 0; index < stats.kinds().length; index++) {
                output.writeByte(stats.kinds()[index].ordinal());output.writeLong(stats.present()[index]);output.writeInt(stats.dictionaries()[index]);
                hash(output, stats.numberHashes()[index]);hash(output, stats.codeHashes()[index]);hash(output, stats.dictionaryHashes()[index]);
            }
            output.flush();checked.on(false);output.write(digest.digest());output.flush();
        }
        if (Files.exists(target)) throw new IOException("Variant metadata already exists.");
        try {Files.move(pending, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE);} catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {Files.move(pending, target);}
    }
    static Data read(VariantCache.Lease lease, Path expectedSource, Runnable cancellation) throws IOException {
        Path path = lease.path("schema");var attributes = VariantCache.regular(path);if (attributes.size() > MAX_BYTES || attributes.size() < 40) throw new IOException("Invalid variant metadata size.");
        var before = VariantSource.Stamp.read(path);var digest = digest();
        try (var checked = new DigestInputStream(new BufferedInputStream(Files.newInputStream(path), 8192), digest);var input = new DataInputStream(checked)) {
            if (input.readInt() != 0x4b465653 || input.readInt() != 1) throw new IOException("Unsupported variant cache metadata.");
            String source = string(input, 65_536);if (!Path.of(source).equals(expectedSource.toAbsolutePath().normalize())) throw new IOException("Variant cache belongs to another selected source.");
            var original = stamp(input);var data = stamp(input);int mode = input.readInt(), rows = input.readInt(), dictionaryBytes = input.readInt(), entries = input.readInt();long written = input.readLong();
            if (mode < 0 || mode > 2 || rows < 0 || dictionaryBytes < 1 || dictionaryBytes > 64 * 1024 * 1024 || entries < 1 || entries > 100_000 || written < 0) throw new IOException("Invalid variant cache limits or row count.");
            int headerCount = count(input, 100_000);var lines = new ArrayList<String>();long headerBytes = 0;
            for (int index = 0; index < headerCount; index++) {cancellation.run();String line = string(input, VariantHeader.MAX_BYTES);headerBytes += line.getBytes(StandardCharsets.UTF_8).length + 1L;if (headerBytes > VariantHeader.MAX_BYTES) throw new IOException("Cached VCF header exceeds 2 MiB.");lines.add(line);}
            var header = VariantHeader.parse(lines);int inferredRows = input.readInt(), width = count(input, VariantSchema.MAX_COLUMNS);long[] present = new long[width], numbers = new long[width], scores = new long[width];
            if (inferredRows != Math.min(rows, VariantSchema.SNIFF_ROWS)) throw new IOException("Variant inference row count differs from its cache.");
            for (int index = 0; index < width; index++) {present[index] = input.readLong();numbers[index] = input.readLong();scores[index] = input.readLong();}
            var inference = new VariantSchema.InferenceState(inferredRows, present, numbers, scores);int columns = count(input, VariantSchema.MAX_COLUMNS);
            var kinds = new VariantSchema.Kind[columns];long[] populated = new long[columns];int[] sizes = new int[columns];byte[][] numericHashes = new byte[columns][], codeHashes = new byte[columns][], dictionaryHashes = new byte[columns][];
            for (int index = 0; index < columns; index++) {
                cancellation.run();int kind = input.readUnsignedByte();populated[index] = input.readLong();sizes[index] = input.readInt();
                if (kind > 1 || populated[index] < 0 || populated[index] > rows || sizes[index] < -1 || sizes[index] > entries) throw new IOException("Invalid variant column metadata.");kinds[index] = VariantSchema.Kind.values()[kind];
                numericHashes[index] = hash(input);codeHashes[index] = hash(input);dictionaryHashes[index] = hash(input);
                if ((kind == 0) != (numericHashes[index] != null) || (sizes[index] >= 0) != (codeHashes[index] != null) || (sizes[index] >= 0) != (dictionaryHashes[index] != null) || kind == 0 && sizes[index] != -1) throw new IOException("Variant column files differ from their kinds.");
            }
            byte[] expected = digest.digest();checked.on(false);if (!MessageDigest.isEqual(expected, exact(input, 32)) || input.read() != -1) throw new IOException("Variant metadata checksum or trailing content differs.");
            before.check(path);lease.unchangedOwner();var result = new Data(source, original, data, mode, rows, header, inference, new VariantColumns.Statistics(kinds, populated, sizes, numericHashes, codeHashes, dictionaryHashes), dictionaryBytes, entries, written);result.schema();return result;
        } catch (IllegalArgumentException invalid) {throw new IOException("Invalid variant metadata content.", invalid);}
    }
    static int count(DataInputStream input, int maximum) throws IOException {int value = input.readInt();if (value < 0 || value > maximum) throw new IOException("Variant cache count exceeds its bound.");return value;}
    static void string(DataOutputStream output, String text) throws IOException {byte[] bytes = text.getBytes(StandardCharsets.UTF_8);output.writeInt(bytes.length);output.write(bytes);}
    static String string(DataInputStream input, int maximum) throws IOException {return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(exact(input, count(input, maximum)))).toString();}
    private static byte[] exact(DataInputStream input, int length) throws IOException {byte[] bytes = input.readNBytes(length);if (bytes.length != length) throw new IOException("Truncated variant cache metadata.");return bytes;}
    private static void hash(DataOutputStream output, byte[] hash) throws IOException {output.writeBoolean(hash != null);if (hash != null) {if (hash.length != 32) throw new IOException("Invalid variant cache digest.");output.write(hash);}}
    private static byte[] hash(DataInputStream input) throws IOException {return input.readBoolean() ? exact(input, 32) : null;}
    private static void stamp(DataOutputStream output, VariantSource.Stamp stamp) throws IOException {output.writeLong(stamp.size());string(output, stamp.modified());string(output, stamp.created());string(output, stamp.key());}
    private static VariantSource.Stamp stamp(DataInputStream input) throws IOException {long size = input.readLong();if (size < 0) throw new IOException("Invalid variant source size.");return new VariantSource.Stamp(size, string(input, 4096), string(input, 4096), string(input, 4096));}
}
