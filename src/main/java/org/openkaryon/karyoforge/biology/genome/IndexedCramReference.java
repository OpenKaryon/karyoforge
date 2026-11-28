package org.openkaryon.karyoforge.biology.genome;

import htsjdk.samtools.SAMSequenceRecord;
import htsjdk.samtools.cram.ref.CRAMReferenceSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;

/** Only the explicitly selected local FAI/GZI windows can supply CRAM reference bases. */
final class IndexedCramReference implements CRAMReferenceSource, AutoCloseable {
    static final int MAX_BASES = 16 * 1024 * 1024;
    private final Path path, fai;
    private final Runnable cancellation;
    private final LinkedHashMap<Path, GenomeFiles.Snapshot> inputs = new LinkedHashMap<>();
    private long dataBytes, indexBytes;
    private boolean closed;
    IndexedCramReference(Path path, Runnable cancellation) throws IOException {
        cancellation.run();
        if (path == null) throw new IOException("CRAM requires an explicitly selected local FASTA reference and its .fai index.");
        this.path = path;this.cancellation = cancellation;
        inputs.put(path, GenomeFiles.snapshot(path));fai = GenomeFiles.fastaIndex(path);
        inputs.put(fai, GenomeFiles.snapshot(fai));
        if (org.openkaryon.karyoforge.data.preview.PreviewFiles.compressed(path.getFileName().toString())) {
            Path gzi = GenomeFiles.gziIndex(path);inputs.put(gzi, GenomeFiles.snapshot(gzi));
        }
    }
    Path source() { return path; }
    long dataBytes() { return dataBytes; }
    long indexBytes() { return indexBytes; }
    @Override public byte[] getReferenceBases(SAMSequenceRecord sequence, boolean tryVariants) {
        return getReferenceBasesByRegion(sequence, 0, sequence.getSequenceLength());
    }
    @Override public byte[] getReferenceBasesByRegion(SAMSequenceRecord sequence, int start, int length) {
        cancellation.run();
        if (closed) throw new IllegalStateException("The explicit local reference is closed.");
        if (start < 0 || length < 0 || length > MAX_BASES || start > sequence.getSequenceLength())
            throw new IllegalArgumentException("CRAM reference requests require a valid interval of at most 16 MiB.");
        if (length == 0) return new byte[0];
        long end = Math.min(sequence.getSequenceLength(), (long) start + length);
        if (end <= start) throw new IllegalArgumentException("The CRAM reference request is outside its contig.");
        try { return bases(sequence.getSequenceName(), start, end); }
        catch (IOException error) { throw new UncheckedIOException("Cannot read the explicit local CRAM reference: " + error.getMessage(), error); }
    }
    private byte[] bases(String contig, int start, long end) throws IOException {
        verify();var selected = FastaIndex.select(fai, contig, cancellation);var entry = selected.entry();
        if (end > entry.length()) throw new IOException("The requested CRAM reference window exceeds its FAI contig length.");
        long first, last, span;
        try { first = entry.physical(start);last = entry.physical(end - 1);span = Math.addExact(Math.subtractExact(last, first), 1); }
        catch (ArithmeticException invalid) { throw new IOException("The CRAM reference FAI geometry overflows its local byte range.", invalid); }
        if (first < 0 || span < 1 || span > 3L * MAX_BASES) throw new IOException("The CRAM reference physical window exceeds its bounded FASTA geometry.");
        byte[] result = new byte[(int) (end - start)];int retained = 0;long consumed = 0;
        try (var input = FastaWindow.open(path, first, last, inputs.get(path).size(), cancellation)) {
            byte[] buffer = new byte[64 * 1024];
            while (consumed < span) {
                cancellation.run();int count = input.read(buffer, (int) Math.min(buffer.length, span - consumed));
                if (count < 0) throw new IOException("The explicit reference ended before its indexed window.");
                for (int offset = 0; offset < count; offset++) {
                    if ((offset & 4095) == 0) cancellation.run();
                    int value = buffer[offset] & 255;long within = (first + consumed + offset - entry.offset()) % entry.width();
                    if (within < entry.bases()) {
                        if (value < 33 || value > 126 || retained == result.length) throw new IOException("The reference sequence differs from its indexed ASCII geometry.");
                        result[retained++] = (byte) (value >= 'a' && value <= 'z' ? value - 32 : value);
                    } else {
                        long gap = entry.width() - entry.bases(), ordinal = within - entry.bases();
                        if (gap == 1 ? value != '\r' && value != '\n' : ordinal == 0 ? value != '\r' : value != '\n')
                            throw new IOException("Reference line endings differ from their existing FAI geometry.");
                    }
                }
                consumed += count;
            }
            dataBytes += input.dataBytes();indexBytes += selected.bytesRead() + input.extraIndexBytes();
        }
        if (retained != result.length) throw new IOException("The indexed CRAM reference base count differs from its requested window.");
        verify();return result;
    }
    private void verify() throws IOException {
        cancellation.run();for (var entry : inputs.entrySet()) GenomeFiles.unchanged(entry.getKey(), entry.getValue());
    }
    @Override public void close() throws IOException { if (!closed) { closed = true;verify(); } }
}
