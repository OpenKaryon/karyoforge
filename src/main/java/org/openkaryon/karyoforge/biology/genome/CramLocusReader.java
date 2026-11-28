package org.openkaryon.karyoforge.biology.genome;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** An existing CRAI drives CRAM decoding with an explicit, bounded local reference. */
final class CramLocusReader {
    static Path index(Path source) throws IOException {
        var data = GenomeFiles.snapshot(source);
        String stem = source.getFileName().toString().replaceFirst("\\.[^.]+$", "");
        for (String suffix : List.of(".crai")) {
            for (Path candidate : List.of(Path.of(source + suffix), source.resolveSibling(stem + suffix))) {
                if (!Files.isRegularFile(candidate)) continue;
                var selected = GenomeFiles.snapshot(candidate);
                if (selected.modified().compareTo(data.modified()) < 0) throw new IOException("The CRAM index is older than its source.");
                if (selected.size() > 64L * 1024 * 1024) throw new IOException("The CRAM index exceeds its 64 MiB limit.");
                return candidate;
            }
        }
        throw new IOException("An existing .crai CRAM index is required. Prepare a consistent index explicitly.");
    }
    GenomeResult query(Path source, GenomeRegion region, Path reference, Runnable cancellation) throws IOException {
        Path index = index(source);
        try (var local = new IndexedCramReference(reference, cancellation)) {
            return new AlignmentLocusReader().query(source, index, region, local, cancellation);
        } catch (java.io.UncheckedIOException failure) { throw failure.getCause(); }
    }
}
