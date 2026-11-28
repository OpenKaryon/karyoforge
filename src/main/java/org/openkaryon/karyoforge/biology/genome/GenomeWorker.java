package org.openkaryon.karyoforge.biology.genome;

import java.io.IOException;
import java.nio.file.Path;

/** Decoder entry point uses only owned arguments and a bounded stdout response. */
public final class GenomeWorker {
    private GenomeWorker() {}
    public static void main(String[] args) throws IOException {
        GenomeResult result;
        try {
            if (args.length != 2) throw new IllegalArgumentException("An indexed source and one explicit locus are required.");
            result = new FastaLocusReader().query(Path.of(args[0]), GenomeRegion.parse(args[1]), () -> {
                if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException("Indexed query cancelled.");
            });
        } catch (IOException | IllegalArgumentException | java.util.concurrent.CancellationException failure) {
            GenomeWire.error(System.out, failure.getMessage());
            return;
        }
        GenomeWire.write(System.out, result);
    }
}
