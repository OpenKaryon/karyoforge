package org.openkaryon.karyoforge.biology.preview;

import org.openkaryon.karyoforge.data.preview.DelimitedPreviewReader;
import org.openkaryon.karyoforge.data.preview.PreviewInput;
import org.openkaryon.karyoforge.data.preview.PreviewReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** A literal VCF record viewer; malformed shape is reported without discarding source values. */
final class VcfPreviewReader extends PreviewReader {
    private static final List<String> STANDARD = List.of("CHROM", "POS", "ID", "REF", "ALT", "QUAL", "FILTER", "INFO");
    private static final String NO_HEADER = "VCF has no #CHROM header yet; standard headings are shown until one is encountered.";

    @Override protected Header readHeader(PreviewInput input) { return new Header(STANDARD, List.of(), List.of(NO_HEADER)); }

    @Override protected ReadRecord readNextRecord(PreviewInput input, ReadContext context) throws IOException {
        while (input.peek() != -1) {
            long offset = input.offset();
            if (input.peek() == '#') {
                input.take();
                if (input.peek() == '#') {
                    var line = input.readPreviewLine(4095);
                    context.metadata("#" + line.text());
                    if (line.clipped()) context.warning("A VCF metadata line is clipped; source bytes are unchanged.");
                    continue;
                }
                var fields = DelimitedPreviewReader.readTabFields(input);
                if (fields == null) { context.metadata("#"); return null; }
                var line = metadata(fields.values());
                context.metadata(line.text());
                if (line.clipped() || !fields.warnings().isEmpty()) context.warning("A VCF header/comment preview is clipped; source bytes are unchanged.");
                if (fields.values().getFirst().equals("CHROM")) {
                    var columns = new ArrayList<>(fields.values());
                    var warnings = new ArrayList<>(fields.warnings());
                    if (columns.size() < 8 || !columns.subList(0, 8).equals(STANDARD)) warnings.add("VCF #CHROM does not declare the eight standard columns in order; literal headings are shown.");
                    if (columns.size() > 8 && (columns.size() < 10 || !columns.get(8).equals("FORMAT") || columns.subList(9, columns.size()).stream().anyMatch(String::isEmpty))) {
                        warnings.add("VCF sample columns normally require FORMAT and nonempty sample names; literal headings are shown.");
                    }
                    columns.set(0, "#CHROM");
                    context.columns(columns);
                    context.headerWarnings(warnings);
                }
                continue;
            }
            var fields = DelimitedPreviewReader.readTabFields(input);
            if (fields == null) return null;
            if (fields.blank()) continue;
            var warnings = new ArrayList<>(fields.warnings());
            if (fields.count() < 8) warnings.add("VCF requires at least 8 tab-separated fields.");
            int columns = context.header().columns().size();
            if (fields.count() <= MAX_COLUMNS && fields.count() != columns) warnings.add("VCF record has " + fields.count() + " fields; the current headings declare " + columns + ". Original values are shown.");
            if (fields.values().size() > 1 && !positive(fields.values().get(1))) warnings.add("VCF POS is not a positive integer; its original value is shown.");
            return new ReadRecord(offset, fields.values(), warnings);
        }
        return null;
    }

    private static boolean positive(String value) {
        try { return Long.parseLong(value) > 0; } catch (NumberFormatException invalid) { return false; }
    }

    private record Metadata(String text, boolean clipped) {}
    private static Metadata metadata(List<String> fields) throws IOException {
        var bytes = new ByteArrayOutputStream(4096);
        bytes.write('#');
        boolean clipped = false;
        for (int index = 0; index < fields.size(); index++) {
            if (index > 0) {
                if (bytes.size() == 4096) { clipped = true; break; }
                bytes.write('\t');
            }
            byte[] value = fields.get(index).getBytes(StandardCharsets.UTF_8);
            int count = Math.min(value.length, 4096 - bytes.size());
            bytes.write(value, 0, count);
            if (count != value.length) { clipped = true; break; }
        }
        String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.IGNORE).decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
        return new Metadata(text, clipped);
    }
}
