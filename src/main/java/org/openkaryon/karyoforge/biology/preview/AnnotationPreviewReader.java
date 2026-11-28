package org.openkaryon.karyoforge.biology.preview;

import org.openkaryon.karyoforge.data.preview.PreviewInput;
import org.openkaryon.karyoforge.data.preview.PreviewReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Literal feature fields with bounded display text; source coordinates and attributes are unchanged. */
final class AnnotationPreviewReader extends PreviewReader {
    enum Format { GFF, GTF, BED }
    private static final int VALUE_BYTES = 4096;
    private static final List<String> FEATURES = List.of("seqid", "source", "type", "start", "end", "score", "strand", "phase", "attributes");
    private static final List<String> BED = List.of("chrom", "chromStart", "chromEnd", "name", "score", "strand", "thickStart", "thickEnd", "itemRgb", "blockCount", "blockSizes", "blockStarts");
    private final Format format;
    AnnotationPreviewReader(Format format) { this.format = format; }
    @Override protected Header readHeader(PreviewInput input) {
        return new Header(format == Format.BED ? BED.subList(0, 3) : FEATURES);
    }

    @Override protected ReadRecord readNextRecord(PreviewInput input, ReadContext context) throws IOException {
        while (input.peek() != -1) {
            long offset = input.offset();
            if (input.peek() == '#') {
                var line = input.readPreviewLine(VALUE_BYTES);
                context.metadata(line.text());
                if (line.clipped()) context.warning("A metadata line is clipped; its source is unchanged.");
                if (format == Format.GFF && line.text().equals("##FASTA")) {
                    context.warning("Embedded GFF FASTA begins here; feature preview ends before sequence records.");
                    return null;
                }
                continue;
            }
            var warnings = new ArrayList<String>();
            List<String> values;
            int count;
            if (format == Format.BED) {
                var line = input.readPreviewLine(64 * 1024);
                if (line.text().isBlank()) continue;
                if (directive(line.text(), "track") || directive(line.text(), "browser")) {
                    context.metadata(clip(line.text(), VALUE_BYTES));
                    if (line.clipped() || line.text().getBytes(StandardCharsets.UTF_8).length > VALUE_BYTES) {
                        context.warning("A metadata line is clipped; its source is unchanged.");
                    }
                    continue;
                }
                String[] fields = line.text().strip().split("\\s+", MAX_COLUMNS + 1);
                values = new ArrayList<>();
                for (int index = 0; index < Math.min(fields.length, MAX_COLUMNS); index++) {
                    String value = clip(fields[index], VALUE_BYTES);
                    if (!value.equals(fields[index]) && !warnings.contains("Field previews are clipped; source values are unchanged.")) {
                        warnings.add("Field previews are clipped; source values are unchanged.");
                    }
                    values.add(value);
                }
                count = fields.length;
                if (line.clipped()) warnings.add("Long BED row is clipped; its source is unchanged.");
                if (count < 3) warnings.add("BED requires at least 3 fields.");
            } else {
                var parsed = tabs(input);
                values = parsed.values(); count = parsed.count(); warnings.addAll(parsed.warnings());
                if (count == 1 && values.getFirst().isEmpty()) continue;
                if (count != 9) warnings.add("GFF/GTF requires 9 tab-separated fields.");
            }
            if (count > MAX_COLUMNS) warnings.add("Columns beyond 256 are omitted from the preview.");
            interval(values, format != Format.BED, warnings);
            var columns = new ArrayList<>(context.header().columns());
            while (columns.size() < values.size()) {
                int index = columns.size();
                columns.add(format == Format.BED && index < BED.size() ? BED.get(index) : "Column " + (index + 1));
            }
            context.columns(columns);
            return new ReadRecord(offset, values, warnings);
        }
        return null;
    }

    private static boolean directive(String text, String prefix) {
        return text.equals(prefix) || (text.startsWith(prefix) && text.length() > prefix.length() && Character.isWhitespace(text.charAt(prefix.length())));
    }

    private record Fields(List<String> values, int count, List<String> warnings) {}
    private static Fields tabs(PreviewInput input) throws IOException {
        var values = new ArrayList<String>();
        var bytes = new ByteArrayOutputStream(VALUE_BYTES);
        int count = 0;
        boolean clipped = false;
        while (true) {
            bytes.reset();
            int next;
            while ((next = input.peek()) != -1 && next != '\t' && next != '\r' && next != '\n') {
                int value = input.take();
                if (bytes.size() < VALUE_BYTES && count < MAX_COLUMNS) bytes.write(value);
                else clipped = true;
            }
            count++;
            if (values.size() < MAX_COLUMNS) values.add(decode(bytes.toByteArray()));
            if (next == '\t') { input.take(); continue; }
            if (next != -1) input.endLine();
            break;
        }
        return new Fields(values, count, clipped ? List.of("Field previews are clipped; source values are unchanged.") : List.of());
    }

    private static void interval(List<String> values, boolean oneBased, List<String> warnings) {
        int startColumn = oneBased ? 3 : 1, endColumn = oneBased ? 4 : 2;
        if (values.size() <= endColumn) return;
        try {
            long start = Long.parseLong(values.get(startColumn)), end = Long.parseLong(values.get(endColumn));
            if (start < (oneBased ? 1 : 0) || end < start) warnings.add("Invalid coordinate interval; original values are shown unchanged.");
        } catch (NumberFormatException invalid) { warnings.add("Coordinates are not integers; original values are shown unchanged."); }
    }

    private static String clip(String value, int limit) throws IOException {
        byte[] data = value.getBytes(StandardCharsets.UTF_8);
        if (data.length <= limit) return value;
        return decode(java.util.Arrays.copyOf(data, limit));
    }
    private static String decode(byte[] data) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.IGNORE)
                .decode(ByteBuffer.wrap(data)).toString();
    }
}
