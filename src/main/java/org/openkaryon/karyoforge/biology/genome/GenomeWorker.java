package org.openkaryon.karyoforge.biology.genome;

import java.io.IOException;
import java.nio.file.Path;

/** Decoder entry point uses only owned arguments and a bounded stdout response. */
public final class GenomeWorker {
    private GenomeWorker() {}
    public static void main(String[] args) throws IOException {
        GenomeResult result;
        try {
            if (args.length < 2 || args.length > 3) throw new IllegalArgumentException("An indexed source and one explicit locus are required.");
            Path source = Path.of(args[0]);var region = GenomeRegion.parse(args[1]);
            Runnable cancellation = () -> {
                if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException("Indexed query cancelled.");
            };
            var kind = GenomeSourceKind.detect(source.getFileName().toString());
            if (kind == null) throw new IOException("A supported indexed local genomic source is required.");
            if ((kind == GenomeSourceKind.CRAM) != (args.length == 3)) throw new IOException("Only CRAM requires an explicit local FASTA reference argument.");
            // This vendor option is confined to the owned decoder, before HTSJDK initialization.
            if (kind == GenomeSourceKind.BAM || kind == GenomeSourceKind.CRAM) System.setProperty("samjdk.use_libdeflate", "false");
            result = switch (kind) {
                case BCF -> new BcfLocusReader().query(source, region, cancellation);
                case BAM -> new BamLocusReader().query(source, region, cancellation);
                case CRAM -> new CramLocusReader().query(source, region, Path.of(args[2]), cancellation);
                case FASTA -> new FastaLocusReader().query(source, region, cancellation);
                case VCF_PLAIN -> new PlainVcfLocusReader().query(source, region, cancellation);
                case VCF_TABIX -> new TabixTextReader().query(source, region, TabixTextReader.Format.VCF, cancellation);
                case BED_TABIX -> new TabixTextReader().query(source, region, TabixTextReader.Format.BED, cancellation);
                case ANNOTATION_TABIX -> new TabixTextReader().query(source, region, TabixTextReader.Format.ANNOTATION, cancellation);
            };
        } catch (IOException | IllegalArgumentException | java.util.concurrent.CancellationException failure) {
            GenomeWire.error(System.out, failure.getMessage());
            return;
        }
        GenomeWire.write(System.out, result);
    }
}
