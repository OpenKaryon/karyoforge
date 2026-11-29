package org.openkaryon.karyoforge.biology.preview;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openkaryon.karyoforge.biology.study.StudyScaffold;
import org.openkaryon.karyoforge.biology.study.StudyTemplate;

import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.*;

public final class StudyInputsPreviewTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    @Test public void generatedStudyInputsWorkWithTheExistingBiologicalReaders() throws Exception {
        var parent = temporary.newFolder("study inputs").toPath();
        var sequence = StudyScaffold.create(parent, "sequence", StudyTemplate.SEQUENCE_QC, () -> false);
        var fasta = new FastaPreviewReader().read(sequence.resolve("data/sequences.fa"), null, () -> {});
        assertEquals(3, fasta.rows().size()); assertEquals("alpha", fasta.rows().getFirst().values().getFirst());
        var variants = StudyScaffold.create(parent, "variants", StudyTemplate.VARIANT_REVIEW, () -> false);
        var vcf = new VcfPreviewReader().read(variants.resolve("data/example.vcf"), null, () -> {});
        assertEquals(2, vcf.rows().size()); assertEquals("10", vcf.rows().getFirst().values().get(1));
        var expression = StudyScaffold.create(parent, "expression", StudyTemplate.EXPRESSION_COUNTS, () -> false);
        assertEquals(List.of("gene\tsample_a\tsample_b", "GENE_A\t10\t12", "GENE_B\t5\t7", "GENE_C\t0\t2"), Files.readAllLines(expression.resolve("data/counts.tsv")));
    }
}
