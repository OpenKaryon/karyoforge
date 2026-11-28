package org.openkaryon.karyoforge.biology.icons;

import org.openkaryon.karyoforge.data.preview.PreviewFiles;
import java.util.Locale;

/** Format recognition is independent of contents, indexes and optional language tooling. */
enum BiologyIconKind {
    FASTA("FA", "FASTA sequences"), FASTQ("FQ", "FASTQ reads"), VARIANT("VC", "VCF / BCF variants"),
    ANNOTATION("GF", "GFF / GTF annotations"), BED("BE", "BED intervals"), BAM("BA", "BAM alignments"),
    CRAM("CR", "CRAM alignments"), H5AD("H5", "H5AD matrix");
    final String label;
    final String description;
    BiologyIconKind(String label, String description) { this.label = label; this.description = description; }
    static BiologyIconKind detect(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".bam")) return BAM;
        if (lower.endsWith(".cram")) return CRAM;
        if (lower.endsWith(".bcf")) return VARIANT;
        if (lower.endsWith(".h5ad")) return H5AD;
        return switch (PreviewFiles.extension(name)) {
            case "fa", "fasta", "fna", "faa", "fas" -> FASTA;
            case "fq", "fastq" -> FASTQ;
            case "vcf" -> VARIANT;
            case "gff", "gff3", "gtf" -> ANNOTATION;
            case "bed" -> BED;
            default -> null;
        };
    }
}
