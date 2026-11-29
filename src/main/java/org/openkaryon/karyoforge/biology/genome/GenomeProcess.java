package org.openkaryon.karyoforge.biology.genome;

import org.openkaryon.karyoforge.data.process.OwnedJavaProcess;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Every explicit query owns current Java through the shared two-slot execution boundary. */
final class GenomeProcess {
    private GenomeProcess() {}
    static int activeChildren() {return OwnedJavaProcess.activeChildren(OwnedJavaProcess.Profile.GENOMIC);}
    static GenomeResult query(Path source, GenomeRegion region, Runnable cancellation) throws IOException {
        return query(source, region, null, cancellation);
    }
    static GenomeResult query(Path source, GenomeRegion region, Path reference, Runnable cancellation) throws IOException {
        cancellation.run();
        var before = GenomeFiles.snapshot(source);
        var indexes = new LinkedHashMap<Path, GenomeFiles.Snapshot>();
        for (var index : GenomeFiles.indexes(source)) indexes.put(index, GenomeFiles.snapshot(index));
        var kind = GenomeSourceKind.detect(source.getFileName().toString());
        var arguments = new ArrayList<>(List.of(source.toAbsolutePath().toString(), region.toString()));
        if (kind == GenomeSourceKind.CRAM) {
            if (reference == null) throw new IOException("CRAM requires an explicitly selected local FASTA reference and its .fai index.");
            reference = reference.toAbsolutePath().normalize();
            indexes.put(reference, GenomeFiles.snapshot(reference));
            Path fai = GenomeFiles.fastaIndex(reference);indexes.put(fai, GenomeFiles.snapshot(fai));
            if (org.openkaryon.karyoforge.data.preview.PreviewFiles.compressed(reference.getFileName().toString())) {
                Path gzi = GenomeFiles.gziIndex(reference);indexes.put(gzi, GenomeFiles.snapshot(gzi));
            }
            arguments.add(reference.toString());
        } else if (reference != null) throw new IOException("An explicit FASTA reference is supported only for CRAM queries.");
        List<Class<?>> dependencies = switch (kind) {
            case BCF -> List.of(htsjdk.variant.bcf2.BCF2Codec.class);
            case VCF_PLAIN -> List.of(htsjdk.samtools.SamReaderFactory.class);
            case BAM, CRAM -> List.of(htsjdk.samtools.SamReaderFactory.class,
                    org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream.class,
                    org.apache.commons.io.IOUtils.class, org.apache.commons.lang3.ArrayUtils.class,
                    org.tukaani.xz.XZInputStream.class);
            default -> List.of();
        };
        var result = execute(GenomeWorker.class, arguments, region, cancellation, Duration.ofSeconds(30), dependencies);
        GenomeFiles.unchanged(source, before);
        for (var entry : indexes.entrySet()) GenomeFiles.unchanged(entry.getKey(), entry.getValue());
        return result;
    }

    static GenomeResult execute(Class<?> main, List<String> args, GenomeRegion expected, Runnable cancellation, Duration timeout) throws IOException {
        return execute(main, args, expected, cancellation, timeout, List.of());
    }
    private static GenomeResult execute(Class<?> main, List<String> args, GenomeRegion expected, Runnable cancellation, Duration timeout, List<Class<?>> dependencies) throws IOException {
        if (timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofMinutes(5)) > 0) throw new IllegalArgumentException("Invalid local decoder deadline.");
        var owned = new ArrayList<Class<?>>();owned.add(GenomeWire.class);owned.addAll(dependencies);
        var result = OwnedJavaProcess.execute(main, args, owned, OwnedJavaProcess.Profile.GENOMIC, timeout, output -> {}, GenomeWire::read, cancellation);
        if (!result.region().equals(expected)) throw new IOException("The local decoder returned a different locus.");return result;
    }
}
