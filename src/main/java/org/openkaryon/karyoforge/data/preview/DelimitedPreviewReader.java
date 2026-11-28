package org.openkaryon.karyoforge.data.preview;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Literal table fields are retained independently of their complete streamed source lengths. */
public final class DelimitedPreviewReader extends PreviewReader {
    private static final int VALUE_BYTES = 4096;
    private final boolean csv;
    private final int delimiter;
    public DelimitedPreviewReader(boolean csv) { this.csv = csv; delimiter = csv ? ',' : '\t'; }

    @Override protected Header readHeader(PreviewInput input) throws IOException {
        var fields = readFields(input, delimiter, csv);
        return fields == null ? new Header(List.of()) : new Header(fields.values(), List.of(), fields.warnings());
    }

    @Override protected ReadRecord readNextRecord(PreviewInput input, ReadContext context) throws IOException {
        while (input.peek() != -1) {
            long offset = input.offset();
            var fields = readFields(input, delimiter, csv);
            if (fields == null) return null;
            if (!fields.blank()) return new ReadRecord(offset, fields.values(), fields.warnings());
        }
        return null;
    }

    public static List<String> readTabRecord(PreviewInput input) throws IOException {
        var fields = readTabFields(input);
        return fields == null ? List.of() : fields.values();
    }
    public static Fields readTabFields(PreviewInput input) throws IOException { return readFields(input, '\t', false); }

    public record Fields(List<String> values, long count, List<String> warnings, boolean blank) {
        public Fields { values = List.copyOf(values); warnings = List.copyOf(warnings); }
    }

    private static Fields readFields(PreviewInput input, int delimiter, boolean quoted) throws IOException {
        if (input.peek() == -1) return null;
        var values = new ArrayList<String>();
        var warnings = new LinkedHashSet<String>();
        var field = new ByteArrayOutputStream(VALUE_BYTES);
        long count = 0;
        boolean inQuotes = false, atStart = true, closedQuote = false, clipped = false, blank = true;
        while (true) {
            int value = input.take();
            if (value == -1) {
                if (inQuotes) throw input.error("Unclosed quoted CSV field");
                count++;
                if (values.size() < MAX_COLUMNS) values.add(decode(field));
                break;
            }
            if (quoted && value == '"') {
                blank = false;
                if (inQuotes) {
                    if (input.peek() == '"') {
                        input.take();
                        if (values.size() < MAX_COLUMNS && field.size() < VALUE_BYTES) field.write('"'); else clipped = true;
                    } else { inQuotes = false; closedQuote = true; }
                    continue;
                }
                if (atStart) { inQuotes = true; atStart = false; continue; }
                warnings.add("Quote in an unquoted CSV field is shown literally.");
            }
            if (!inQuotes && (value == delimiter || value == '\r' || value == '\n')) {
                count++;
                if (values.size() < MAX_COLUMNS) values.add(decode(field));
                field.reset(); atStart = true; closedQuote = false;
                if (value == delimiter) { blank = false; continue; }
                if (value == '\r' && input.peek() == '\n') input.take();
                break;
            }
            blank = false;
            if (closedQuote) warnings.add("Characters after a closing CSV quote are shown literally.");
            atStart = false;
            if (values.size() < MAX_COLUMNS && field.size() < VALUE_BYTES) field.write(value); else clipped = true;
        }
        if (clipped) warnings.add("Field previews are clipped to 4 KiB; the complete record was scanned.");
        if (count > MAX_COLUMNS) warnings.add("Columns beyond 256 are omitted from the preview (record has " + count + " fields).");
        return new Fields(values, count, List.copyOf(warnings), blank);
    }
    private static String decode(ByteArrayOutputStream field) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.IGNORE).decode(ByteBuffer.wrap(field.toByteArray())).toString();
    }
}
