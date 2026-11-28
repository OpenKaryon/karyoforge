package org.openkaryon.karyoforge.biology.genome;

import org.openkaryon.karyoforge.data.preview.IndexedBgzfInput;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Existing TBI/CSI chunks bound direct BGZF reads and literal overlapping records. */
final class TabixTextReader {
    enum Format { VCF, BED, ANNOTATION }
    private static final long MAX_DATA_BYTES = 128L * 1024 * 1024;
    static Path index(Path source) throws IOException {
        var data = GenomeFiles.snapshot(source);
        String stem = source.getFileName().toString().replaceFirst("\\.[^.]+$", "");
        for (String suffix : List.of(".tbi", ".csi")) {
            for (Path path : List.of(Path.of(source + suffix), source.resolveSibling(stem + suffix))) {
                if (!Files.isRegularFile(path)) continue;
                var selected = GenomeFiles.snapshot(path);
                if (selected.modified().compareTo(data.modified()) < 0) throw new IOException("The genomic index is older than its source.");
                if (selected.size() > TabixChunks.MAX_INDEX_BYTES) throw new IOException("The genomic index exceeds its 64 MiB file limit.");
                return path;
            }
        }
        throw new IOException("An existing .tbi or text .csi index is required. Prepare a consistent index explicitly.");
    }
    GenomeResult query(Path path, GenomeRegion region, Format format, Runnable cancellation) throws IOException {
        cancellation.run();var before = GenomeFiles.snapshot(path);Path index = index(path);var indexBefore = GenomeFiles.snapshot(index);
        var selection = TabixChunks.read(index, region, cancellation);
        var items = new ArrayList<GenomeResult.Item>();boolean limited = false;long rawBytes = 0;var decoded = new DecodeBudget();
        if (!selection.chunks().isEmpty()) {
            for (var chunk : selection.chunks()) {
                if ((chunk.start() >>> 16) >= before.size() || (chunk.end() >>> 16) > before.size()
                        || (chunk.end() >>> 16) == before.size() && (chunk.end() & 0xffff) != 0)
                    throw new IOException("The selected genomic chunk is outside its local BGZF source.");
            }
            try (var input = new IndexedBgzfInput(path, selection.chunks().getFirst().start(), MAX_DATA_BYTES, cancellation)) {
                boolean first = true;
                for (var chunk : selection.chunks()) {
                    if (!first) input.seek(chunk.start());first = false;
                    while (input.virtualOffset() < chunk.end()) {
                        cancellation.run();String line = line(input, decoded, cancellation);if (line == null) break;
                        if (line.isEmpty() || line.startsWith("#")) continue;
                        var item = item(line, region, format);
                        if (item == null) continue;
                        if (items.size() == GenomeResult.MAX_ITEMS) { limited = true;break; }
                        items.add(item);
                    }
                    if (limited) break;
                }
                rawBytes = input.bytesRead();
            }
        }
        cancellation.run();GenomeFiles.unchanged(path, before);GenomeFiles.unchanged(index, indexBefore);
        return new GenomeResult(region, "Tabix " + selection.kind() + " indexed chunk query", items,
                List.of("Raw UTF-8 rows limited to 64 KiB; detail previews limited to 4 KiB.",
                        format == Format.BED ? "BED starts converted from 0-based to 1-based display; empty intervals have no overlapping bases." : "1-based inclusive coordinates retained.",
                        "Decoded indexed text bytes: " + decoded.consumed + "; decoded index bytes: " + selection.decodedBytes()), limited, rawBytes, selection.rawBytes());
    }
    static GenomeResult.Item item(String line, GenomeRegion region, Format format) throws IOException {
        if (line.isEmpty() || line.startsWith("#")) return null;
        String[] fields = line.split("\t", 13);
        int required = format == Format.VCF ? 8 : format == Format.BED ? 3 : 9;
        if (fields.length < required) throw new IOException("Malformed indexed text row; expected at least " + required + " columns.");
        if (!fields[0].equals(region.contig())) return null;
        int start, end;
        try {
            int position = Integer.parseInt(fields[format == Format.ANNOTATION ? 3 : 1]);
            start = format == Format.BED ? Math.addExact(position, 1) : position;
            end = format == Format.VCF ? Math.addExact(start, fields[3].length() - 1)
                    : Integer.parseInt(fields[format == Format.BED ? 2 : 4]);
            if (format == Format.VCF) for (String value : fields[7].split(";"))
                if (value.startsWith("END=")) end = Integer.parseInt(value.substring(4));
        } catch (NumberFormatException | ArithmeticException invalid) { throw new IOException("Invalid indexed genomic coordinate.", invalid); }
        if (format == Format.BED && end == start - 1 && end >= 0) return null;
        if (start < 1 || end < start) throw new IOException("Invalid indexed genomic interval.");
        if (start > region.end() || end < region.start()) return null;
        String name = fields[format == Format.VCF ? 2 : format == Format.ANNOTATION ? 2 : Math.min(3, fields.length - 1)];
        boolean reverse = format != Format.VCF && fields.length > (format == Format.BED ? 5 : 6)
                && fields[format == Format.BED ? 5 : 6].equals("-");
        return new GenomeResult.Item(format == Format.VCF ? "variant" : "feature", prefix(name, GenomeResult.MAX_NAME_BYTES), start, end, reverse, prefix(line, GenomeResult.MAX_DETAIL_BYTES));
    }
    private static String line(IndexedBgzfInput input, DecodeBudget decoded, Runnable cancellation) throws IOException {
        var bytes = new ByteArrayOutputStream(1024);int value;
        while (true) {
            if (decoded.consumed == MAX_DATA_BYTES) throw new IOException("Indexed text reached the 128 MiB decode budget. Narrow the locus.");
            if ((decoded.consumed & 4095) == 0) cancellation.run();value = input.read();
            if (value < 0) break;decoded.consumed++;
            if (value == '\n') break;if (value == '\r') continue;
            if (value == 0) throw new IOException("Indexed genomic rows cannot contain NUL bytes.");
            if (bytes.size() == 64 * 1024) throw new IOException("The indexed text row exceeds its 64 KiB read limit. Use the bounded record preview.");
            bytes.write(value);
        }
        if (value < 0 && bytes.size() == 0) return null;
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
    }
    private static String prefix(String value, int limit) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.IGNORE)
                .decode(ByteBuffer.wrap(encoded, 0, Math.min(limit, encoded.length))).toString();
    }
    private static final class DecodeBudget { long consumed; }
}
