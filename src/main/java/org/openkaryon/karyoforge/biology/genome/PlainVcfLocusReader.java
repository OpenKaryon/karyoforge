package org.openkaryon.karyoforge.biology.genome;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Existing IDX chunks only; no source header scan, index generation or embedded-path access. */
final class PlainVcfLocusReader {
    static Path index(Path source) throws IOException {
        var data = GenomeFiles.snapshot(source);
        String stem = source.getFileName().toString().replaceFirst("\\.[^.]+$", "");
        for (Path path : List.of(Path.of(source + ".idx"), source.resolveSibling(stem + ".idx"))) {
            if (!Files.isRegularFile(path)) continue;
            var selected = GenomeFiles.snapshot(path);
            if (selected.modified().compareTo(data.modified()) < 0) throw new IOException("The VCF IDX index is older than its source.");
            if (selected.size() > TribbleChunks.MAX_INDEX_BYTES) throw new IOException("The VCF IDX index exceeds its 64 MiB limit.");
            return path;
        }
        throw new IOException("An existing .idx index is required for plain VCF. Prepare a consistent index explicitly.");
    }
    GenomeResult query(Path path, GenomeRegion region, Runnable cancellation) throws IOException {
        cancellation.run();var before = GenomeFiles.snapshot(path);Path index = index(path);var indexBefore = GenomeFiles.snapshot(index);
        var selection = TribbleChunks.read(index, before.size(), region, cancellation);
        var items = new ArrayList<GenomeResult.Item>();boolean limited = false;long rawBytes;
        try (var source = new LocalHtsInput(path, 128L * 1024 * 1024, false, cancellation)) {
            for (var chunk : selection.chunks()) {
                if (chunk.start() > 0) {
                    source.seek(chunk.start() - 1);
                    if (source.read() != '\n') throw new IOException("The VCF IDX chunk starts inside a source row.");
                }
                source.seek(chunk.start());
                try (var input = new BufferedInputStream(new InputStream() {
                    long remaining = chunk.end() - chunk.start();
                    @Override public int read() throws IOException { if (remaining == 0) return -1;int value = source.read();if (value >= 0) remaining--;return value; }
                    @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                        if (length == 0) return 0;if (remaining == 0) return -1;
                        int count = source.read(bytes, offset, (int) Math.min(remaining, length));if (count > 0) remaining -= count;return count;
                    }
                }, 8192)) {
                    String line;
                    while ((line = line(input, chunk.end() == before.size(), cancellation)) != null) {
                        cancellation.run();var item = TabixTextReader.item(line, region, TabixTextReader.Format.VCF);
                        if (item == null) continue;
                        if (items.size() == GenomeResult.MAX_ITEMS) { limited = true;break; }
                        items.add(item);
                    }
                }
                if (limited) break;
            }
            rawBytes = source.bytesRead();
        }
        cancellation.run();GenomeFiles.unchanged(path, before);GenomeFiles.unchanged(index, indexBefore);
        return new GenomeResult(region, "VCF IDX " + selection.kind() + " indexed chunk query", items,
                List.of("Literal UTF-8 VCF rows limited to 64 KiB; detail previews limited to 4 KiB.",
                        "Existing index source names are ignored; only the selected local file is read.",
                        "1-based inclusive REF spans and explicit INFO/END retained."), limited, rawBytes, selection.bytesRead());
    }
    private static String line(InputStream input, boolean sourceEnd, Runnable cancellation) throws IOException {
        var bytes = new ByteArrayOutputStream(1024);int value;
        while (true) {
            if ((bytes.size() & 4095) == 0) cancellation.run();value = input.read();
            if (value < 0) {
                if (bytes.size() == 0) return null;
                if (!sourceEnd) throw new IOException("The VCF IDX chunk ends inside a source row.");
                break;
            }
            if (value == '\n') break;
            if (value == 0) throw new IOException("VCF rows cannot contain NUL bytes.");
            if (bytes.size() == 65_536) throw new IOException("The VCF row exceeds its 64 KiB read limit. Use the bounded record preview.");
            bytes.write(value);
        }
        byte[] selected = bytes.toByteArray();int length = selected.length;
        if (length > 0 && selected[length - 1] == '\r') length--;
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(selected, 0, length)).toString();
    }
}
