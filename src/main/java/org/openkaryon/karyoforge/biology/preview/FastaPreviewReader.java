package org.openkaryon.karyoforge.biology.preview;

import org.openkaryon.karyoforge.data.preview.PreviewInput;
import org.openkaryon.karyoforge.data.preview.PreviewReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

final class FastaPreviewReader extends PreviewReader {
    @Override protected Header readHeader(PreviewInput input) {
        return new Header(List.of("Identifier", "Description", "Length", "GC %", "Sequence"));
    }
    @Override protected ReadRecord readNextRecord(PreviewInput input, ReadContext context) throws IOException {
        var header = SequencePreview.readName(input, '>', "FASTA");
        if (header == null) return null;
        var sequence = new SequencePreview();
        while (input.peek() != -1 && input.peek() != '>') sequence.readLine(input, true);
        var warnings = new ArrayList<>(header.warnings());
        if (sequence.length() == 0) warnings.add("Empty FASTA sequence.");
        if (sequence.invalidSequence()) warnings.add("Sequence contains characters outside letters, *, - and ?. Source values are unchanged.");
        if (sequence.clipped()) warnings.add("Sequence preview is clipped; length and GC were counted over the complete streamed record.");
        return new ReadRecord(header.offset(), List.of(header.id(), header.description(), Long.toString(sequence.length()), sequence.gcPercent(), sequence.text()), warnings);
    }
}
