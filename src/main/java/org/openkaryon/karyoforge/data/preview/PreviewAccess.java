package org.openkaryon.karyoforge.data.preview;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.zip.GZIPInputStream;

/** Per-page local transport; decompressed record offsets are separate from BGZF virtual offsets. */
final class PreviewAccess implements AutoCloseable {
    enum Mode {
        PLAIN("Local byte seek"), GZIP("Gzip sequential decompression"), BGZF("BGZF block seek");
        final String label;
        Mode(String label) { this.label = label; }
    }
    private final InputStream source;
    private final BgzfInput blocks;
    private final Mode mode;

    private PreviewAccess(InputStream source, BgzfInput blocks, Mode mode) {
        this.source = source; this.blocks = blocks; this.mode = mode;
    }

    static PreviewAccess open(Path path, long logicalOffset, long virtualOffset, Runnable cancellation) throws IOException {
        cancellation.run();
        if (logicalOffset < 0) throw new IOException("Negative preview record offset.");
        if (!PreviewFiles.compressed(path.getFileName().toString())) {
            var channel = FileChannel.open(path, StandardOpenOption.READ);
            try {
                if (virtualOffset >= 0 || logicalOffset > channel.size()) throw new IOException("The local preview cursor is outside its source.");
                channel.position(logicalOffset);
                return new PreviewAccess(new BufferedInputStream(Channels.newInputStream(channel), 16 * 1024), null, Mode.PLAIN);
            } catch (IOException | RuntimeException failure) { channel.close(); throw failure; }
        }
        if (BgzfInput.matches(path, cancellation)) {
            var blocks = new BgzfInput(path, virtualOffset < 0 ? 0 : virtualOffset, cancellation);
            try {
                if (virtualOffset < 0) skip(blocks, logicalOffset, cancellation);
                return new PreviewAccess(blocks, blocks, Mode.BGZF);
            } catch (IOException | RuntimeException failure) { blocks.close(); throw failure; }
        }
        if (virtualOffset >= 0) throw new IOException("The BGZF cursor no longer matches this compressed source.");
        var raw = new BufferedInputStream(Channels.newInputStream(FileChannel.open(path, StandardOpenOption.READ)), 64 * 1024);
        InputStream stream = raw;
        try {
            stream = new BufferedInputStream(new GZIPInputStream(raw, 64 * 1024), 16 * 1024);
            skip(stream, logicalOffset, cancellation);
            return new PreviewAccess(stream, null, Mode.GZIP);
        } catch (IOException | RuntimeException failure) { stream.close(); throw failure; }
    }

    private static void skip(InputStream source, long remaining, Runnable cancellation) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        while (remaining > 0) {
            cancellation.run();
            int count = source.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (count < 0) throw new IOException("The compressed cursor is beyond the decoded source. Reload the preview.");
            remaining -= count;
        }
        cancellation.run();
    }

    InputStream source() { return source; }
    long virtualOffset() { return blocks == null ? -1 : blocks.virtualOffset(); }
    Mode mode() { return mode; }
    @Override public void close() throws IOException { source.close(); }
}
