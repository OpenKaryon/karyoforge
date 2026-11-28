package org.openkaryon.karyoforge.data.preview;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** Local BGZF block access with bounded allocation before inflation and measured raw I/O. */
final class BgzfInput extends InputStream {
    private final FileChannel channel;
    private final Runnable cancellation;
    private final long maxRawBytes;
    private byte[] decoded = new byte[0];
    private int index;
    private long block, nextBlock, bytesRead;
    private long mark = -1;

    static boolean matches(Path path, Runnable cancellation) throws IOException {
        cancellation.run();
        try (var source = FileChannel.open(path, StandardOpenOption.READ)) {
            byte[] header = new byte[12];
            var fixed = ByteBuffer.wrap(header);
            while (fixed.hasRemaining()) {
                cancellation.run();
                if (source.read(fixed) < 0) return false;
            }
            if (!gzipExtra(header)) return false;
            int length = ushort(header, 10);
            byte[] extra = new byte[length];
            var buffer = ByteBuffer.wrap(extra);
            while (buffer.hasRemaining()) {
                cancellation.run();
                if (source.read(buffer) < 0) throw new IOException("Truncated gzip extra header.");
            }
            return blockSize(extra) >= 0;
        }
    }

    BgzfInput(Path path, long virtualOffset, Runnable cancellation) throws IOException {
        this(path, virtualOffset, cancellation, Long.MAX_VALUE);
    }

    BgzfInput(Path path, long virtualOffset, Runnable cancellation, long maxRawBytes) throws IOException {
        if (maxRawBytes < 1) throw new IllegalArgumentException("A positive BGZF read budget is required.");
        this.maxRawBytes = maxRawBytes;
        this.cancellation = cancellation;
        channel = FileChannel.open(path, StandardOpenOption.READ);
        try {
            seek(virtualOffset);
        } catch (IOException | RuntimeException failure) {
            channel.close();
            throw failure;
        }
    }

    long virtualOffset() {
        return index == decoded.length ? nextBlock << 16 : (block << 16) | index;
    }

    long bytesRead() { return bytesRead; }

    void seek(long offset) throws IOException {
        cancellation.run();
        if (offset < 0) throw new IOException("The BGZF virtual cursor is outside the supported local range.");
        long physical = offset >>> 16;
        int within = (int) (offset & 0xffff);
        long size = channel.size();
        if (physical > size || physical == size && within != 0) throw new IOException("BGZF cursor is beyond the source file.");
        if (physical == size) { block = nextBlock = size; decoded = new byte[0]; index = 0; return; }
        load(physical);
        if (within > decoded.length) throw new IOException("BGZF cursor is beyond its decoded block.");
        index = within;
    }

    @Override public int read() throws IOException {
        while (index == decoded.length) {
            cancellation.run();
            if (nextBlock == channel.size()) return -1;
            load(nextBlock);
        }
        return decoded[index++] & 255;
    }

    @Override public int read(byte[] target, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, target.length);
        if (length == 0) return 0;
        int first = read();
        if (first < 0) return -1;
        target[offset] = (byte) first;
        int count = Math.min(length - 1, decoded.length - index);
        System.arraycopy(decoded, index, target, offset + 1, count);
        index += count;
        return count + 1;
    }

    @Override public void close() throws IOException { channel.close(); }

    @Override public boolean markSupported() { return true; }
    @Override public void mark(int readlimit) { mark = virtualOffset(); }
    @Override public void reset() throws IOException {
        if (mark < 0) throw new IOException("No BGZF mark is set.");
        seek(mark);
    }

    private void load(long physical) throws IOException {
        cancellation.run();
        channel.position(physical);
        byte[] header = new byte[12];
        fully(header);
        if (!gzipExtra(header)) throw new IOException("Malformed BGZF member header.");
        int extraLength = ushort(header, 10);
        // A member includes its header, deflate stream and eight-byte footer.
        if (extraLength > 65_536 - 22) throw new IOException("BGZF extra header exceeds the member limit.");
        byte[] extra = new byte[extraLength];
        fully(extra);
        int memberLength = blockSize(extra);
        int headerLength = header.length + extra.length;
        if (memberLength < headerLength + 10 || memberLength > 65_536) throw new IOException("Invalid BGZF BSIZE.");
        byte[] body = new byte[memberLength - headerLength];
        fully(body);
        long expectedSize = uint(body, body.length - 4);
        if (expectedSize > 65_536) throw new IOException("BGZF ISIZE exceeds the 64 KiB decode limit.");
        byte[] result = new byte[65_537];
        var inflater = new Inflater(true);
        try {
            inflater.setInput(body, 0, body.length - 8);
            int count = 0;
            while (!inflater.finished()) {
                cancellation.run();
                int read = inflater.inflate(result, count, result.length - count);
                count += read;
                if (count > 65_536) throw new IOException("BGZF decoded block exceeds 64 KiB.");
                if (read == 0 && !inflater.finished()) throw new IOException("Incomplete BGZF deflate stream.");
            }
            if (count != expectedSize || inflater.getRemaining() != 0) throw new IOException("BGZF decoded size or member boundary differs.");
            var crc = new CRC32();
            crc.update(result, 0, count);
            if (crc.getValue() != uint(body, body.length - 8)) throw new IOException("BGZF CRC differs.");
            decoded = java.util.Arrays.copyOf(result, count);
            index = 0; block = physical; nextBlock = physical + memberLength;
        } catch (DataFormatException invalid) {
            throw new IOException("Invalid BGZF deflate data.", invalid);
        } finally { inflater.end(); }
    }

    private void fully(byte[] bytes) throws IOException {
        if (bytes.length > maxRawBytes - bytesRead) throw new IOException("The indexed BGZF source reached its raw-byte read budget.");
        var buffer = ByteBuffer.wrap(bytes);
        while (buffer.hasRemaining()) {
            cancellation.run();
            int read = channel.read(buffer);
            if (read < 0) throw new IOException("Truncated BGZF member.");
            bytesRead += read;
        }
    }

    private static boolean gzipExtra(byte[] header) {
        return (header[0] & 255) == 31 && (header[1] & 255) == 139 && header[2] == 8 && header[3] == 4;
    }

    private static int blockSize(byte[] extra) throws IOException {
        int size = -1, offset = 0;
        while (offset < extra.length) {
            if (extra.length - offset < 4) throw new IOException("Truncated gzip extra subfield.");
            int length = ushort(extra, offset + 2);
            if (length > extra.length - offset - 4) throw new IOException("Invalid gzip extra subfield length.");
            if (extra[offset] == 'B' && extra[offset + 1] == 'C') {
                if (length != 2 || size >= 0) throw new IOException("Invalid or duplicate BGZF BC subfield.");
                size = ushort(extra, offset + 4) + 1;
            }
            offset += 4 + length;
        }
        return size;
    }
    private static int ushort(byte[] bytes, int offset) { return (bytes[offset] & 255) | ((bytes[offset + 1] & 255) << 8); }
    private static long uint(byte[] bytes, int offset) {
        return Integer.toUnsignedLong((bytes[offset] & 255) | ((bytes[offset + 1] & 255) << 8) | ((bytes[offset + 2] & 255) << 16) | ((bytes[offset + 3] & 255) << 24));
    }
}
