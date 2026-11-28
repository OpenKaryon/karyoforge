package org.openkaryon.karyoforge.biology.preview;

import org.openkaryon.karyoforge.data.preview.PreviewInput;
import org.openkaryon.karyoforge.data.preview.PreviewReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

final class FastqPreviewReader extends PreviewReader {
    @Override protected Header readHeader(PreviewInput input) {
        return new Header(List.of("Identifier", "Description", "Length", "Sequence", "Quality"));
    }
    @Override protected ReadRecord readNextRecord(PreviewInput input, ReadContext context) throws IOException {
        var header = SequencePreview.readName(input, '@', "FASTQ");
        if (header == null) return null;
        var sequence = new SequencePreview();
        while (input.peek() != '+') {
            if (input.peek() == -1) throw input.error("FASTQ record is missing its + separator");
            sequence.readLine(input, false);
        }
        var separator = input.readPreviewLine(4096);
        var warnings = new ArrayList<>(header.warnings());
        String repeated = separator.text().substring(1);
        if (!repeated.isEmpty() && !repeated.equals(header.definition())) warnings.add("Repeated + definition differs from the @ definition.");
        if (separator.clipped()) warnings.add("Long + definition is clipped in this preview.");
        var quality = new SequencePreview();
        while (quality.length() < sequence.length()) {
            if (input.peek() == -1) throw input.error("FASTQ quality is shorter than its sequence");
            quality.readLine(input, false);
        }
        if (quality.length() != sequence.length()) throw input.error("FASTQ quality is longer than its sequence");
        if (sequence.length() == 0) warnings.add("Empty FASTQ sequence.");
        if (sequence.invalidSequence()) warnings.add("FASTQ sequence has non-sequence characters or whitespace.");
        if (quality.invalidQuality()) warnings.add("Quality has characters outside printable ASCII 33–126; no quality encoding is inferred.");
        if (sequence.clipped() || quality.clipped()) warnings.add("Sequence and quality previews are clipped; full lengths were checked by streaming.");
        return new ReadRecord(header.offset(), List.of(header.id(), header.description(), Long.toString(sequence.length()), sequence.text(), quality.text()), warnings);
    }
}
