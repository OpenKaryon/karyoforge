package org.openkaryon.karyoforge.biology.variant;

import org.openkaryon.karyoforge.data.preview.IndexedBgzfInput;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;

/** Strict local line reads retain plain byte cursors or BGZF virtual cursors and bounded complete rows. */
final class VariantSource implements AutoCloseable {
    record Stamp(long size, String modified, String created, String key) {
        static Stamp read(Path path) throws IOException {
            BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);if (!attributes.isRegularFile()) throw new IOException("Select a regular local VCF file.");return new Stamp(attributes.size(), attributes.lastModifiedTime().toString(), attributes.creationTime().toString(), Objects.toString(attributes.fileKey(), ""));
        }
        void check(Path path) throws IOException {if (!equals(read(path))) throw new IOException("Variant source or cache changed. Reload a consistent source.");}
    }
    record Line(long offset, String text, int bytes, int checksum) {}
    private final InputStream input;
    private final IndexedBgzfInput bgzf;
    private final Runnable cancellation;
    private final long length;
    private long position, heldOffset;
    private int held = -2;
    VariantSource(Path path, boolean compressed, long offset, Runnable cancellation) throws IOException {
        this.cancellation = cancellation;length = Math.max(1, Stamp.read(path).size());
        if (compressed) {bgzf = new IndexedBgzfInput(path, offset, Long.MAX_VALUE, cancellation);input = bgzf;}
        else {
            bgzf = null;var channel = FileChannel.open(path, StandardOpenOption.READ);
            try {if (offset < 0 || offset > channel.size()) throw new IOException("Variant cursor is outside its local source.");channel.position(offset);input = new BufferedInputStream(Channels.newInputStream(channel), 64 * 1024);position = offset;}
            catch (IOException | RuntimeException failure) {channel.close();throw failure;}
        }
    }
    double fraction() {return Math.min(1, (bgzf == null ? position : bgzf.virtualOffset() >>> 16) / (double) length);}
    private long cursor() {return held == -2 ? bgzf == null ? position : bgzf.virtualOffset() : heldOffset;}
    private int peek() throws IOException {
        if (held == -2) {heldOffset = bgzf == null ? position : bgzf.virtualOffset();held = input.read();}return held;
    }
    private int take() throws IOException {int value = peek();held = -2;if (value >= 0) position++;return value;}
    Line next(int maximum) throws IOException {
        cancellation.run();long offset = cursor();if (peek() < 0) return null;var bytes = new ByteArrayOutputStream(Math.min(maximum, 4096));
        while (peek() >= 0 && peek() != '\r' && peek() != '\n') {
            if (bytes.size() == maximum) throw new IOException("VCF line exceeds its " + maximum + " byte bound.");
            if ((bytes.size() & 8191) == 0) cancellation.run();int value = take();if (value == 0) throw new IOException("VCF line contains a NUL.");bytes.write(value);
        }
        if (peek() == '\r') {take();if (peek() == '\n') take();}else if (peek() == '\n') take();
        byte[] encoded = bytes.toByteArray();var crc = new java.util.zip.CRC32();crc.update(encoded);String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(encoded)).toString();cancellation.run();return new Line(offset, text, bytes.size(), (int) crc.getValue());
    }
    static boolean gzip(Path path) throws IOException {try (var input = Files.newInputStream(path)) {return input.read() == 31 && input.read() == 139;}}
    static boolean bgzf(Path path) throws IOException {
        try (var input = Files.newInputStream(path)) {
            byte[] fixed = input.readNBytes(12);if (fixed.length != 12 || fixed[0] != 31 || (fixed[1] & 255) != 139 || (fixed[3] & 4) == 0) return false;
            int length = (fixed[10] & 255) | (fixed[11] & 255) << 8;byte[] extra = input.readNBytes(length);if (extra.length != length) throw new IOException("Truncated gzip extra metadata.");
            for (int index = 0; index + 4 <= extra.length;) {
                int count = (extra[index + 2] & 255) | (extra[index + 3] & 255) << 8;if (count > extra.length - index - 4) throw new IOException("Invalid gzip extra metadata.");
                if (extra[index] == 'B' && extra[index + 1] == 'C') {if (count != 2) throw new IOException("Invalid BGZF block-size subfield.");return true;}index += 4 + count;
            }
            return false;
        }
    }
    @Override public void close() throws IOException {input.close();}
}
