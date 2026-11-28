package org.openkaryon.karyoforge.biology.genome;

import org.openkaryon.karyoforge.data.preview.PreviewFiles;

/** Only implemented indexed transports are offered; other files retain their ordinary previews. */
enum GenomeSourceKind {
    FASTA, BAM, CRAM, BCF, VCF_PLAIN, VCF_TABIX, BED_TABIX, ANNOTATION_TABIX;
    static GenomeSourceKind detect(String name) {
        if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".bam")) return BAM;
        if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".cram")) return CRAM;
        if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".bcf")) return BCF;
        return switch (PreviewFiles.extension(name)) {
            case "fa", "fasta", "fna", "faa", "fas" -> FASTA;
            case "vcf" -> PreviewFiles.compressed(name) ? VCF_TABIX : VCF_PLAIN;
            case "bed" -> PreviewFiles.compressed(name) ? BED_TABIX : null;
            case "gff", "gff3", "gtf" -> PreviewFiles.compressed(name) ? ANNOTATION_TABIX : null;
            default -> null;
        };
    }
}
