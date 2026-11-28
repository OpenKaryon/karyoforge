package org.openkaryon.karyoforge.data.preview;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

/** Direct local indexed BGZF reads share the preview decoder's CRC and member validation. */
public final class IndexedBgzfInput extends InputStream {
    private final BgzfInput source;
    public IndexedBgzfInput(Path path, long virtualOffset, long maxRawBytes, Runnable cancellation) throws IOException {
        source = new BgzfInput(path, virtualOffset, cancellation, maxRawBytes);
    }
    public void seek(long virtualOffset) throws IOException { source.seek(virtualOffset); }
    public long bytesRead() { return source.bytesRead(); }
    public long virtualOffset() { return source.virtualOffset(); }
    @Override public int read() throws IOException { return source.read(); }
    @Override public int read(byte[] target, int offset, int length) throws IOException { return source.read(target, offset, length); }
    @Override public void close() throws IOException { source.close(); }
}
