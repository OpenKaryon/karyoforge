package org.openkaryon.karyoforge.data.preview;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/** Explicit log snapshots; tail alignment inspects only the final bounded raw-byte window. */
public final class LogPreviewReader extends PreviewReader {
    private static final int TAIL_BYTES = 64 * 1024;
    private static final List<String> COLUMNS = List.of("Line / record", "Text");

    private final boolean tailEnabled;
    public LogPreviewReader() { this(true); }
    public LogPreviewReader(boolean tailEnabled) { this.tailEnabled = tailEnabled; }

    @Override protected Header readHeader(PreviewInput input) { return new Header(COLUMNS); }
    @Override public boolean supportsTail() { return tailEnabled; }

    @Override protected ReadRecord readNextRecord(PreviewInput input, ReadContext context) throws IOException {
        long offset = input.offset();
        var line = input.readPreviewLine(4096);
        return new ReadRecord(offset, List.of(Long.toString(context.number()), line.text()),
                line.clipped() ? List.of("Long line preview is clipped; the source is unchanged.") : List.of());
    }

    @Override public Cursor tail(Path path, Runnable cancellation) throws IOException {
        cancellation.run();
        if (!tailEnabled || PreviewFiles.compressed(path.getFileName().toString())) throw new IOException("Tail requires an uncompressed log; use record paging for compressed logs.");
        var before = stamp(path);
        long offset = Math.max(0, before.size() - TAIL_BYTES);
        if (offset > 0) {
            long rawStart = offset - 1;
            var bytes = ByteBuffer.allocate((int) (before.size() - rawStart));
            try (var source = FileChannel.open(path, StandardOpenOption.READ)) {
                source.position(rawStart);
                while (bytes.hasRemaining()) {
                    cancellation.run();
                    if (source.read(bytes) < 0) throw new IOException("The log changed during tail alignment. Read Tail again.");
                }
            }
            byte[] data = bytes.array();
            int index = 1;
            if (data[0] == '\r') {
                if (data[index] == '\n') index++;
            } else if (data[0] != '\n') {
                while (index < data.length && data[index] != '\r' && data[index] != '\n') {
                    if ((index & 4095) == 0) cancellation.run();
                    index++;
                }
                if (index < data.length) {
                    int ending = data[index++];
                    if (ending == '\r' && index < data.length && data[index] == '\n') index++;
                }
            }
            offset = rawStart + index;
        }
        cancellation.run();
        if (!before.equals(stamp(path))) throw new IOException("The log changed during tail alignment. Read Tail again.");
        var header = new Header(COLUMNS, List.of("Tail window: at most the last 64 KiB. Partial first lines are omitted; line numbers are relative to this window."));
        return new Cursor(offset, 1, header, before);
    }
}
