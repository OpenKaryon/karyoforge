package org.openkaryon.karyoforge.biology.variant;

import org.junit.Test;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public final class VariantDefaultColumnsTest {
    private static VariantRuntime.Column column(String name, long present) {return new VariantRuntime.Column(name, VariantSchema.Kind.TEXT, present, "", false, false);}
    private static VariantRuntime.Summary summary(List<VariantRuntime.Column> columns) {return new VariantRuntime.Summary(2, false, 0, null, false, columns);}
    private static List<String> names(VariantRuntime.Summary summary) {return java.util.Arrays.stream(VariantDefaultColumns.select(summary).columns()).mapToObj(index -> summary.columns().get(index).name()).toList();}
    @Test public void initialViewUsesFixedNamesRatherThanTheFirstEightOrPopulatedArbitraryInfo() {
        var source = summary(List.of(column("NOTE", 2), column("ALT", 0), column("FILTER", 2), column("POS", 2), column("ID", 2), column("CHROM", 2), column("REF", 2), column("QUAL", 2), column("INFO", 2)));
        assertEquals(List.of("CHROM", "POS", "REF", "ALT"), names(source));
    }
    @Test public void eachPreferredGroupChoosesItsFirstPopulatedAliasInDeclaredPriority() {
        var source = summary(List.of(column("Gene_Name", 2), column("SYMBOL", 0), column("Annotation", 1), column("Consequence", 2), column("CLNSIG", 1), column("clinvar_ClinicalSignificance", 0), column("AlphaMissense", 2), column("AlphaMissense_score", 1), column("am_pathogenicity", 0)));
        assertEquals(List.of("Gene_Name", "Consequence", "CLNSIG", "AlphaMissense_score"), names(source));
    }
    @Test public void preferredGroupOrderAndCaseInsensitiveLookupDoNotFollowSchemaPosition() {
        var source = summary(List.of(column("cadd_phred", 1), column("REVEL_score", 2), column("SpliceAI_max", 1), column("gnomAD_max_AF", 1), column("hgvs.p", 1), column("HGVSc", 1), column("Annotation_Impact", 1), column("annotation", 1), column("symbol", 1)));
        assertEquals(List.of("symbol", "annotation", "Annotation_Impact", "HGVSc", "hgvs.p", "gnomAD_max_AF", "SpliceAI_max", "REVEL_score", "cadd_phred"), names(source));
    }
    @Test public void sampleDefaultsUsePopulatedExactSuffixesAndKeepSchemaOrderAfterAnnotations() {
        var source = summary(List.of(column("B:DP", 1), column("A:VAF", 1), column("A:Zygosity", 2), column("EMPTY:DP", 0), column("lower:dp", 1), column("GQ", 1), column("S:GT", 2), column("SYMBOL", 1)));
        assertEquals(List.of("SYMBOL", "B:DP", "A:VAF", "A:Zygosity"), names(source));
    }
    @Test public void emptySourceRetainsFixedFieldsAndOmitsEmptyPreferredAndSampleFields() {
        var source = new VariantRuntime.Summary(0, false, 0, null, false, List.of(column("CHROM", 0), column("POS", 0), column("REF", 0), column("ALT", 0), column("SYMBOL", 0), column("S:DP", 0)));
        assertEquals(List.of("CHROM", "POS", "REF", "ALT"), names(source));assertEquals(0, VariantDefaultColumns.select(source).omitted());
    }
    @Test public void maximumSchemaIsBoundedWithoutDuplicatingOrLosingTheOmissionCount() {
        var columns = new ArrayList<VariantRuntime.Column>();for (String fixed : List.of("CHROM", "POS", "REF", "ALT")) columns.add(column(fixed, 2));
        for (int index = 4; index < VariantSchema.MAX_COLUMNS; index++) columns.add(column("S" + index + ":DP", 1));
        var source = summary(columns);var chosen = VariantDefaultColumns.select(source);int[] selected = chosen.columns();assertEquals(256, selected.length);assertEquals(3840, chosen.omitted());for (int index = 0; index < selected.length; index++) assertEquals(index, selected[index]);
        selected[0] = 99;assertEquals(0, chosen.columns()[0]);assertEquals(VariantSchema.MAX_COLUMNS, source.columns().size());
    }
    @Test public void chooserLabelsKeepLiteralNamesAndIndependentlyDescribeEmptyAndDerivedFields() {
        assertEquals("<html>NOTE (empty in this file)", VariantDefaultColumns.label(column("<html>NOTE", 0)));
        assertEquals("S:VAF (derived)", VariantDefaultColumns.label(new VariantRuntime.Column("S:VAF", VariantSchema.Kind.NUMBER, 1, "", false, true)));
        assertEquals("S:VAF (empty in this file) (derived)", VariantDefaultColumns.label(new VariantRuntime.Column("S:VAF", VariantSchema.Kind.NUMBER, 0, "", false, true)));
    }
    @Test public void presenceAfterTheInferenceWindowStillMakesTheAnnotationVisible() throws Exception {
        var root = Files.createTempDirectory("variant-column-presence");var source = root.resolve("late.vcf");
        try {
            try (var writer = Files.newBufferedWriter(source)) {
                writer.write("##fileformat=VCFv4.3\n##INFO=<ID=REVEL,Number=1,Type=Float,Description=\"Score\">\n#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\n");
                for (int row = 0; row <= VariantSchema.SNIFF_ROWS; row++) writer.write("chr1\t" + (row + 1) + "\t.\tA\tG\t.\tPASS\t" + (row == VariantSchema.SNIFF_ROWS ? "REVEL=0.9" : ".") + "\n");
            }
            try (var store = VariantStore.open(source, root.resolve("cache"), (fraction, rows) -> {}, () -> {})) {
                var columns = new ArrayList<VariantRuntime.Column>();for (int index = 0; index < store.schema().columns().size(); index++) {var column = store.schema().columns().get(index);columns.add(new VariantRuntime.Column(column.name(), column.kind(), store.present(index), "", false, column.derived()));}
                var complete = new VariantRuntime.Summary(store.rows(), false, 0, null, false, columns);assertEquals(List.of("CHROM", "POS", "REF", "ALT", "REVEL"), names(complete));assertEquals(1, complete.columns().get(store.schema().indexOf("REVEL")).present());
            }
        }finally {try (var paths = Files.walk(root)) {for (var path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);}}
    }
}
