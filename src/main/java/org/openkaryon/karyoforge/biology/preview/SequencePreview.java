package org.openkaryon.karyoforge.biology.preview;

import org.openkaryon.karyoforge.data.preview.PreviewInput;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Full streamed byte counts and bounded UTF-8 display text belong to one record. */
final class SequencePreview {
    private static final int DISPLAY_BYTES = 4096;
    private final ByteArrayOutputStream text = new ByteArrayOutputStream(DISPLAY_BYTES);
    private long length, gc;
    private boolean invalidSequence, invalidQuality;

    void readLine(PreviewInput input, boolean fasta) throws IOException {
        int value;
        while ((value = input.peek()) != -1 && value != '\r' && value != '\n') {
            input.take();
            if (fasta && (value == ' ' || value == '\t')) continue;
            if (text.size() < DISPLAY_BYTES) text.write(value);
            length++;
            if (value == 'C' || value == 'c' || value == 'G' || value == 'g') gc++;
            if (!(value >= 'A' && value <= 'Z' || value >= 'a' && value <= 'z' || value == '*' || value == '-' || value == '?')) invalidSequence = true;
            if (value < 33 || value > 126) invalidQuality = true;
        }
        if (value != -1) input.endLine();
    }
    long length() { return length; }
    boolean clipped() { return length > text.size(); }
    boolean invalidSequence() { return invalidSequence; }
    boolean invalidQuality() { return invalidQuality; }
    String gcPercent() { return length == 0 ? "" : String.format(Locale.ROOT, "%.2f", 100.0 * gc / length); }
    String text() throws IOException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.IGNORE).decode(ByteBuffer.wrap(text.toByteArray())).toString();
    }

    static Name readName(PreviewInput input, int marker, String format) throws IOException {
        while (input.peek() != -1) {
            long offset = input.offset();
            var line = input.readPreviewLine(DISPLAY_BYTES);
            if (line.text().isBlank()) continue;
            if (line.text().charAt(0) != marker) throw new IOException("Expected a " + format + " header starting with " + (char) marker + " at byte " + offset + ".");
            String definition = line.text().substring(1);
            String value = definition.strip();
            int split = 0;
            while (split < value.length() && !Character.isWhitespace(value.charAt(split))) split++;
            var warnings = new ArrayList<String>();
            if (value.isEmpty()) warnings.add(format + " definition has no identifier.");
            if (line.clipped()) warnings.add("Long definition line is clipped in this preview.");
            return new Name(offset, value.substring(0, split), value.substring(split).stripLeading(), definition, warnings);
        }
        return null;
    }
    record Name(long offset, String id, String description, String definition, List<String> warnings) {
        Name { warnings = List.copyOf(warnings); }
    }
}
