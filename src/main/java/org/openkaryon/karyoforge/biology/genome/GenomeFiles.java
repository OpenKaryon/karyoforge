package org.openkaryon.karyoforge.biology.genome;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Objects;

/** Only explicitly selected local files and their existing indexes are opened. */
final class GenomeFiles {
    private GenomeFiles() {}
    record Snapshot(long size, FileTime modified, FileTime created, Object key) {}
    static Snapshot snapshot(Path path) throws IOException {
        var attrs = Files.readAttributes(path, BasicFileAttributes.class);
        if (!attrs.isRegularFile()) throw new IOException("Indexed queries require regular local files.");
        return new Snapshot(attrs.size(), attrs.lastModifiedTime(), attrs.creationTime(), attrs.fileKey());
    }
    static Path fastaIndex(Path source) throws IOException {
        var data = snapshot(source);
        Path index = Path.of(source + ".fai");
        if (!Files.isRegularFile(index)) throw new IOException("An existing .fai index is required. Prepare a consistent index explicitly.");
        var selected = snapshot(index);
        if (selected.modified().compareTo(data.modified()) < 0) throw new IOException("The FASTA index is older than its data file.");
        if (selected.size() > 8L * 1024 * 1024) throw new IOException("The FASTA index exceeds the 8 MiB limit.");
        return index;
    }
    static Path gziIndex(Path source) throws IOException {
        var data = snapshot(source);
        Path index = Path.of(source + ".gzi");
        if (!Files.isRegularFile(index)) throw new IOException("BGZF FASTA requires an existing .gzi index alongside its .fai index.");
        var selected = snapshot(index);
        if (selected.modified().compareTo(data.modified()) < 0) throw new IOException("The GZI index is older than its compressed FASTA source.");
        if (selected.size() > GziIndex.MAX_BYTES) throw new IOException("The GZI index exceeds the 64 MiB read limit.");
        return index;
    }
    static java.util.List<Path> indexes(Path source) throws IOException {
        var kind = GenomeSourceKind.detect(source.getFileName().toString());
        if (kind == null) throw new IOException("A supported indexed local genomic source is required.");
        if (kind == GenomeSourceKind.BAM) return java.util.List.of(BamLocusReader.index(source));
        if (kind == GenomeSourceKind.CRAM) return java.util.List.of(CramLocusReader.index(source));
        if (kind == GenomeSourceKind.BCF) return java.util.List.of(BcfLocusReader.index(source));
        if (kind == GenomeSourceKind.VCF_PLAIN) return java.util.List.of(PlainVcfLocusReader.index(source));
        if (kind != GenomeSourceKind.FASTA) return java.util.List.of(TabixTextReader.index(source));
        Path fai = fastaIndex(source);
        return org.openkaryon.karyoforge.data.preview.PreviewFiles.compressed(source.getFileName().toString())
                ? java.util.List.of(fai, gziIndex(source)) : java.util.List.of(fai);
    }
    static void unchanged(Path path, Snapshot before) throws IOException {
        if (!Objects.equals(before, snapshot(path))) throw new IOException("Genomic data or index changed during the query. Reload a consistent file set.");
    }
}
