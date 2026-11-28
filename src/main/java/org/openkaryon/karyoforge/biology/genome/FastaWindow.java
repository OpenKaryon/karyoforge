package org.openkaryon.karyoforge.biology.genome;

import org.openkaryon.karyoforge.data.preview.IndexedBgzfInput;
import org.openkaryon.karyoforge.data.preview.PreviewFiles;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** FAI positions address the uncompressed stream; GZI selects its existing compressed block. */
final class FastaWindow implements AutoCloseable {
    private final InputStream source;
    private final IndexedBgzfInput compressed;
    private final long indexBytes;
    private long decoded;
    private FastaWindow(InputStream source, IndexedBgzfInput compressed, long indexBytes) {
        this.source = source; this.compressed = compressed; this.indexBytes = indexBytes;
    }
    static FastaWindow open(Path path, long first, long last, long sourceSize, Runnable cancellation) throws IOException {
        if (PreviewFiles.compressed(path.getFileName().toString())) {
            var location = GziIndex.locate(path, GenomeFiles.gziIndex(path), first, cancellation);
            var source = new IndexedBgzfInput(path, location.virtualOffset(), 128L * 1024 * 1024, cancellation);
            return new FastaWindow(source, source, location.indexBytes());
        }
        if (last >= sourceSize) throw new IOException("Indexed FASTA window is outside the source.");
        var channel = FileChannel.open(path, StandardOpenOption.READ);
        try { channel.position(first); return new FastaWindow(Channels.newInputStream(channel), null, 0); }
        catch (IOException | RuntimeException failure) { channel.close(); throw failure; }
    }
    int read(byte[] bytes, int length) throws IOException {
        int count = source.read(bytes, 0, length);
        if (count > 0) decoded += count;
        return count;
    }
    long dataBytes() { return compressed == null ? decoded : compressed.bytesRead(); }
    long extraIndexBytes() { return indexBytes; }
    String access() { return compressed == null ? "FASTA indexed subsequence lookup" : "BGZF FASTA indexed FAI/GZI block lookup"; }
    @Override public void close() throws IOException { source.close(); }
}
