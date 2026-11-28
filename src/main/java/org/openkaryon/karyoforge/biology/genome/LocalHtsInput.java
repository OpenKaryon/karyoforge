package org.openkaryon.karyoforge.biology.genome;

import htsjdk.samtools.seekablestream.SeekableStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;

/** Explicit local HTS streams retain a measured cumulative physical-read budget across seeks. */
final class LocalHtsInput extends SeekableStream {
    private final Path path;
    private final FileChannel channel;
    private final Runnable cancellation;
    private final long maximum, size;
    private final boolean bgzf;
    private long position, count, blockStart;
    private byte[] block;
    LocalHtsInput(Path path, long maximum, boolean bgzf, Runnable cancellation) throws IOException {
        if (maximum < 1) throw new IllegalArgumentException("A positive local I/O budget is required.");
        cancellation.run();GenomeFiles.snapshot(path);
        this.path = path;this.maximum = maximum;this.bgzf = bgzf;this.cancellation = cancellation;
        channel = FileChannel.open(path, StandardOpenOption.READ);size = channel.size();
    }
    long bytesRead() { return count; }
    @Override public long length() { return size; }
    @Override public long position() { return position; }
    @Override public boolean eof() { return position >= size; }
    @Override public String getSource() { return path.toString(); }
    @Override public void seek(long offset) throws IOException {
        cancellation.run();
        if (offset < 0 || offset > size) throw new IOException("The local HTS seek is outside its source.");
        position = offset;
    }
    @Override public int read() throws IOException {
        byte[] one = new byte[1];return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
    }
    @Override public int read(byte[] bytes, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, bytes.length);cancellation.run();
        if (length == 0) return 0;if (position == size) return -1;
        if (!bgzf) {
            int selected = (int) Math.min(length, size - position);
            require(selected);channel.position(position);
            int read = channel.read(ByteBuffer.wrap(bytes, offset, selected));
            if (read > 0) { position += read;count += read; }
            return read;
        }
        int copied = 0;
        while (copied < length && position < size) {
            cancellation.run();
            if (block == null || position < blockStart || position >= blockStart + block.length) loadBlock();
            int start = (int) (position - blockStart), selected = Math.min(length - copied, block.length - start);
            System.arraycopy(block, start, bytes, offset + copied, selected);
            position += selected;copied += selected;
        }
        return copied;
    }
    private void loadBlock() throws IOException {
        channel.position(position);byte[] header = new byte[18];fully(header, 0, header.length);
        if ((header[0] & 255) != 31 || (header[1] & 255) != 139 || header[2] != 8 || header[3] != 4
                || header[10] != 6 || header[11] != 0 || header[12] != 'B' || header[13] != 'C' || header[14] != 2 || header[15] != 0)
            throw new IOException("A canonical BGZF member is required for indexed BAM reads.");
        int total = (header[16] & 255) + ((header[17] & 255) << 8) + 1;
        if (total < 26 || total > 65_536 || total > size - position) throw new IOException("Invalid local BGZF member size.");
        byte[] selected = new byte[total];System.arraycopy(header, 0, selected, 0, header.length);
        fully(selected, header.length, total - header.length);
        long decoded = Integer.toUnsignedLong(ByteBuffer.wrap(selected, total - 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt());
        if (decoded > 65_536) throw new IOException("BGZF decoded member size exceeds 64 KiB.");
        validate(selected, decoded);
        blockStart = position;block = selected;
    }
    private static void validate(byte[] member, long expectedSize) throws IOException {
        var inflater = new java.util.zip.Inflater(true);var crc = new java.util.zip.CRC32();
        byte[] buffer = new byte[8192];long decoded = 0;
        try {
            inflater.setInput(member, 18, member.length - 26);
            while (!inflater.finished()) {
                int read = inflater.inflate(buffer);
                if (read == 0 && !inflater.finished()) throw new IOException("Incomplete local BGZF deflate stream.");
                decoded += read;if (decoded > 65_536) throw new IOException("BGZF inflation exceeds 64 KiB.");
                crc.update(buffer, 0, read);
            }
            long expectedCrc = Integer.toUnsignedLong(ByteBuffer.wrap(member, member.length - 8, 4).order(ByteOrder.LITTLE_ENDIAN).getInt());
            if (decoded != expectedSize || inflater.getRemaining() != 0 || crc.getValue() != expectedCrc)
                throw new IOException("The local BGZF member failed CRC or decoded-size validation.");
        } catch (java.util.zip.DataFormatException invalid) { throw new IOException("Invalid local BGZF deflate stream.", invalid); }
        finally { inflater.end(); }
    }
    private void fully(byte[] bytes, int offset, int length) throws IOException {
        require(length);var buffer = ByteBuffer.wrap(bytes, offset, length);
        while (buffer.hasRemaining()) {
            cancellation.run();int read = channel.read(buffer);
            if (read < 0) throw new IOException("Truncated local HTS member.");count += read;
        }
    }
    private void require(int length) throws IOException {
        if (length > maximum - count) throw new IOException("The indexed HTS query reached its cumulative I/O budget. Narrow the locus.");
    }
    @Override public void close() throws IOException { channel.close(); }
}
