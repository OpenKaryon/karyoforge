package org.openkaryon.karyoforge.data.preview;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/** A bounded byte cursor. Page cursors refer to record boundaries in the original file. */
public final class PreviewInput implements Closeable {
    private static final long MAX_REQUEST_BYTES = 64L * 1024 * 1024;
    private final InputStream source;
    private final PreviewAccess access;
    private long lookaheadVirtual = -1;
    private final long start;
    private final Runnable cancellation;
    private long offset;
    private int lookahead = -2;
    private int utf8Remaining;
    private int utf8Min = 0x80;
    private int utf8Max = 0xbf;

    PreviewInput(Path path, long offset, Runnable cancellation) throws IOException {
        this(path, offset, -1, cancellation);
    }

    PreviewInput(Path path, long offset, long virtualOffset, Runnable cancellation) throws IOException {
        this.start = offset;
        this.offset = offset;
        this.cancellation = cancellation;
        access = PreviewAccess.open(path, offset, virtualOffset, cancellation);
        source = access.source();
    }

    public long virtualOffset() { return lookahead == -2 ? access.virtualOffset() : lookaheadVirtual; }
    public String accessMode() { return access.mode().label; }

    public long offset() { return offset; }

    public int peek() throws IOException {
        if (lookahead == -2) {
            if ((offset - start) % 8192 == 0) cancellation.run();
            lookaheadVirtual = access.virtualOffset();
            lookahead = source.read();
            if (lookahead == -1 && utf8Remaining != 0) throw error("Incomplete UTF-8 character");
        }
        return lookahead;
    }

    public int take() throws IOException {
        int value = peek();
        if (value == -1) return -1;
        if (offset - start >= MAX_REQUEST_BYTES) throw error("Preview reached its 64 MiB reading limit");
        validate(value);
        lookahead = -2;
        offset++;
        return value;
    }

    void skipBom() throws IOException {
        if (offset == 0 && peek() == 0xef) {
            // A leading 0xef also occurs in ordinary UTF-8 text. Read ahead without consuming it.
            source.mark(2);
            int second = source.read();
            int third = source.read();
            source.reset();
            if (second == 0xbb && third == 0xbf) {
                take();
                take();
                take();
            }
        }
    }

    /** Read a bounded UTF-8 line and consume its original line ending. */
    public String readLine(int limit, String label) throws IOException {
        var bytes = new ByteArrayOutputStream();
        int value;
        while ((value = peek()) != -1 && value != '\r' && value != '\n') {
            if (bytes.size() == limit) throw error(label + " exceeds " + limit + " bytes");
            bytes.write(take());
        }
        if (value != -1) endLine();
        return bytes.toString(StandardCharsets.UTF_8);
    }

    public record Line(String text, boolean clipped) {}

    /** Consume a complete validated source line while retaining only a bounded UTF-8 prefix. */
    public Line readPreviewLine(int limit) throws IOException {
        if (limit < 0) throw new IllegalArgumentException("Invalid line preview limit.");
        var bytes = new ByteArrayOutputStream(Math.min(limit, 4096));
        boolean clipped = false;
        int value;
        while ((value = peek()) != -1 && value != '\r' && value != '\n') {
            value = take();
            if (bytes.size() < limit) bytes.write(value);
            else clipped = true;
        }
        if (value != -1) endLine();
        String text = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.IGNORE)
                .decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString();
        return new Line(text, clipped);
    }

    public void endLine() throws IOException {
        int end = take();
        if (end == '\r' && peek() == '\n') take();
    }

    public IOException error(String message) {
        return new IOException(message + (access.mode() == PreviewAccess.Mode.PLAIN ? " at byte " : " at decoded byte ") + offset + ".");
    }

    private void validate(int value) throws IOException {
        if (utf8Remaining > 0) {
            if (value < utf8Min || value > utf8Max) throw error("Invalid UTF-8 continuation byte");
            utf8Remaining--;
            utf8Min = 0x80;
            utf8Max = 0xbf;
        } else if (value == 0) {
            throw error("NUL is not supported in a text preview");
        } else if (value < 0x80) {
            return;
        } else if (value >= 0xc2 && value <= 0xdf) {
            utf8Remaining = 1;
        } else if (value >= 0xe0 && value <= 0xef) {
            utf8Remaining = 2;
            if (value == 0xe0) utf8Min = 0xa0;
            if (value == 0xed) utf8Max = 0x9f;
        } else if (value >= 0xf0 && value <= 0xf4) {
            utf8Remaining = 3;
            if (value == 0xf0) utf8Min = 0x90;
            if (value == 0xf4) utf8Max = 0x8f;
        } else {
            throw error("Invalid UTF-8 byte");
        }
    }

    @Override public void close() throws IOException { access.close(); }
}
