package org.openkaryon.karyoforge.data.preview;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Pages from exact byte offsets without retaining a stream or loading the entire file. */
public abstract class PreviewReader {
    public static final int MAX_ROWS = 200;
    public static final int MAX_COLUMNS = 256;
    private static final int PAGE_CHAR_TARGET = 768 * 1024;
    private static final long PAGE_BYTE_TARGET = 2L * 1024 * 1024;

    protected abstract Header readHeader(PreviewInput input) throws IOException;

    /** Basic formats override this adapter; structured formats override readNextRecord. */
    protected List<String> readRecord(PreviewInput input, Header header) throws IOException {
        throw new UnsupportedOperationException("Implement a record reader.");
    }

    /** A null record ends the data section, which may precede the physical end of the file. */
    protected ReadRecord readNextRecord(PreviewInput input, ReadContext context) throws IOException {
        long offset = input.offset();
        var values = readRecord(input, context.header());
        return values == null ? null : new ReadRecord(offset, values, List.of());
    }

    public boolean supportsTail() { return false; }
    public Cursor tail(Path path, Runnable cancellation) throws IOException {
        throw new IOException("Tail is not available for this format.");
    }

    /** A null cursor starts a new snapshot. Later pages must carry their original snapshot. */
    public final Page read(Path path, Cursor cursor, Runnable cancellation) throws IOException {
        cancellation.run();
        Stamp stamp = stamp(path);
        long start = cursor == null ? 0 : cursor.offset();
        long number = cursor == null ? 1 : cursor.number();
        if (cursor != null && !stamp.equals(cursor.stamp())) {
            throw new IOException("The source file changed. Reload the preview before paging.");
        }
        if (start < 0 || (!PreviewFiles.compressed(path.getFileName().toString()) && start > stamp.size())) throw new IOException("The preview cursor is outside the source file.");
        try (var input = new PreviewInput(path, start, cursor == null ? -1 : cursor.virtualOffset(), cancellation)) {
            Header original;
            if (start == 0) {
                input.skipBom();
                var initial = readHeader(input);
                original = cursor == null ? initial : cursor.header();
            }
            else original = cursor.header();
            var context = new ReadContext(original);
            var rows = new ArrayList<Row>();
            int chars = 0;
            boolean sectionEnded = false;
            while (rows.size() < MAX_ROWS && input.peek() != -1) {
                long before = input.offset();
                context.number = number + rows.size();
                var record = readNextRecord(input, context);
                if (record == null) { sectionEnded = true; break; }
                if (input.offset() <= before || record.offset() < before || record.offset() >= input.offset()) {
                    throw new IllegalStateException("A preview record must identify consumed source bytes.");
                }
                rows.add(new Row(number + rows.size(), record.offset(), record.values(), record.warnings()));
                for (String field : record.values()) chars += field.length();
                if (chars >= PAGE_CHAR_TARGET || input.offset() - start >= PAGE_BYTE_TARGET) {
                    if (input.peek() != -1) context.warning(chars >= PAGE_CHAR_TARGET
                            ? "Page preview text budget reached; continue with Next."
                            : "Page scan budget reached; continue with Next.");
                    break;
                }
            }
            var header = context.header();
            Cursor next = sectionEnded || input.peek() == -1 ? null : new Cursor(input.offset(), number + rows.size(), header, stamp, input.virtualOffset());
            cancellation.run();
            if (!stamp.equals(stamp(path))) throw new IOException("The source file changed during reading. Reload the preview.");
            return new Page(new Cursor(start, number, original, stamp, cursor == null ? -1 : cursor.virtualOffset()), rows, next, input.offset() - start, header, context.warnings(), input.accessMode());
        }
    }

    protected static Stamp stamp(Path path) throws IOException {
        var attributes = Files.readAttributes(path, BasicFileAttributes.class);
        if (!attributes.isRegularFile()) throw new IOException("Preview requires a regular local file.");
        return new Stamp(attributes.size(), attributes.lastModifiedTime(), attributes.creationTime(), attributes.fileKey());
    }

    /** Mutable state belongs to one page read, never to the reusable reader instance. */
    protected static final class ReadContext {
        private List<String> columns;
        private final ArrayList<String> metadata;
        private final LinkedHashSet<String> warnings = new LinkedHashSet<>();
        private final LinkedHashSet<String> headerWarnings;
        private int metadataChars;
        private long number;
        ReadContext(Header header) {
            columns = header.columns();
            headerWarnings = new LinkedHashSet<>(header.warnings());
            metadata = new ArrayList<>(header.metadata());
            metadataChars = metadata.stream().mapToInt(String::length).sum();
        }
        public Header header() { return new Header(columns, metadata, List.copyOf(headerWarnings)); }
        public long number() { return number; }
        public List<String> warnings() {
            var all = new LinkedHashSet<>(headerWarnings);
            all.addAll(warnings);
            return List.copyOf(all);
        }
        public void headerWarnings(List<String> texts) {
            headerWarnings.clear();
            headerWarnings.addAll(texts);
        }
        public void warning(String text) { warnings.add(text); }
        public void columns(List<String> names) {
            if (names.size() > MAX_COLUMNS) throw new IllegalArgumentException("Preview column limit exceeded.");
            columns = List.copyOf(names);
        }
        public void metadata(String text) {
            int remaining = 64 * 1024 - metadataChars;
            if (metadata.size() >= 256 || remaining <= 0) { warning("Additional metadata remains in Text."); return; }
            int end = Math.min(text.length(), remaining);
            if (end < text.length() && end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) end--;
            metadata.add(text.substring(0, end));
            metadataChars += end;
            if (end < text.length()) warning("Additional metadata remains in Text.");
        }
    }

    protected record ReadRecord(long offset, List<String> values, List<String> warnings) {
        public ReadRecord { values = List.copyOf(values); warnings = List.copyOf(warnings); }
    }
    public record Stamp(long size, FileTime modified, FileTime created, Object key) {}
    public record Header(List<String> columns, List<String> metadata, List<String> warnings) {
        public Header(List<String> columns, List<String> metadata) { this(columns, metadata, List.of()); }
        public Header(List<String> columns) { this(columns, List.of()); }
        public Header { columns = List.copyOf(columns); metadata = List.copyOf(metadata); warnings = List.copyOf(warnings); }
    }
    public record Cursor(long offset, long number, Header header, Stamp stamp, long virtualOffset) {
        public Cursor(long offset, long number, Header header, Stamp stamp) { this(offset, number, header, stamp, -1); }
    }
    public record Row(long number, long offset, List<String> values, List<String> warnings) {
        public Row(long number, long offset, List<String> values) { this(number, offset, values, List.of()); }
        public Row { values = List.copyOf(values); warnings = List.copyOf(warnings); }
    }
    public record Page(Cursor start, List<Row> rows, Cursor next, long scannedBytes, Header header, List<String> warnings, String accessMode) {
        public Page(Cursor start, List<Row> rows, Cursor next, long scannedBytes, Header header, List<String> warnings) {
            this(start, rows, next, scannedBytes, header, warnings, "Local byte seek");
        }
        public Page(Cursor start, List<Row> rows, Cursor next, long scannedBytes) {
            this(start, rows, next, scannedBytes, start.header(), List.of());
        }
        public Page { rows = List.copyOf(rows); warnings = List.copyOf(warnings); }
        public List<String> columns() { return header.columns(); }
    }
}
