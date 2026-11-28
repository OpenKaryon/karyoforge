package org.openkaryon.karyoforge.biology.genome;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Existing BAI/CSI indexes drive a strict, local-only BAM overlap query. */
final class BamLocusReader {
    static Path index(Path source) throws IOException {
        var data = GenomeFiles.snapshot(source);
        String stem = source.getFileName().toString().replaceFirst("\\.[^.]+$", "");
        for (String suffix : List.of(".bai", ".csi")) {
            for (Path candidate : List.of(Path.of(source + suffix), source.resolveSibling(stem + suffix))) {
                if (!Files.isRegularFile(candidate)) continue;
                var selected = GenomeFiles.snapshot(candidate);
                if (selected.modified().compareTo(data.modified()) < 0) throw new IOException("The BAM index is older than its source.");
                if (selected.size() > 64L * 1024 * 1024) throw new IOException("The BAM index exceeds its 64 MiB limit.");
                return candidate;
            }
        }
        throw new IOException("An existing .bai or .csi BAM index is required. Prepare a consistent index explicitly.");
    }
    GenomeResult query(Path source, GenomeRegion region, Runnable cancellation) throws IOException {
        return new AlignmentLocusReader().query(source, index(source), region, null, cancellation);
    }
}
