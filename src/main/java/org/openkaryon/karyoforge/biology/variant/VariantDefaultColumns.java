package org.openkaryon.karyoforge.biology.variant;

import java.util.LinkedHashSet;
import java.util.List;

/** Initial native view from complete-source presence counts; hidden fields remain selectable. */
final class VariantDefaultColumns {
    static final int MAX_VISIBLE = 256;
    private static final List<List<String>> PREFERRED = List.of(
        List.of("SYMBOL", "Gene_Name"), List.of("Consequence", "Annotation"), List.of("IMPACT", "Annotation_Impact"),
        List.of("HGVSc", "HGVS.c"), List.of("HGVSp", "HGVS.p"), List.of("gnomAD_max_AF"),
        List.of("clinvar_ClinicalSignificance", "CLNSIG", "ClinVar_CLNSIG", "CLIN_SIG"), List.of("SpliceAI_max"),
        List.of("REVEL", "REVEL_score"), List.of("am_pathogenicity", "AlphaMissense_score", "AlphaMissense"), List.of("CADD_PHRED"));
    record Selection(int[] columns, int omitted) {
        Selection {columns = columns.clone();}
        @Override public int[] columns() {return columns.clone();}
    }
    private VariantDefaultColumns() {}
    static Selection select(VariantRuntime.Summary summary) {
        var selected = new LinkedHashSet<Integer>();
        for (String fixed : List.of("CHROM", "POS", "REF", "ALT")) {int index = index(summary, fixed);if (index >= 0) selected.add(index);}
        for (var aliases : PREFERRED) for (String alias : aliases) {
            int index = index(summary, alias);if (index >= 0 && summary.columns().get(index).present() > 0) {selected.add(index);break;}
        }
        for (int index = 0; index < summary.columns().size(); index++) {
            var column = summary.columns().get(index);String name = column.name();
            if (column.present() > 0 && (name.endsWith(":Zygosity") || name.endsWith(":VAF") || name.endsWith(":DP"))) selected.add(index);
        }
        return new Selection(selected.stream().limit(MAX_VISIBLE).mapToInt(Integer::intValue).toArray(), Math.max(0, selected.size() - MAX_VISIBLE));
    }
    static String label(VariantRuntime.Column column) {
        return column.name() + (column.present() == 0 ? " (empty in this file)" : "") + (column.derived() ? " (derived)" : "");
    }
    private static int index(VariantRuntime.Summary summary, String name) {
        for (int index = 0; index < summary.columns().size(); index++) if (summary.columns().get(index).name().equalsIgnoreCase(name)) return index;return -1;
    }
}
