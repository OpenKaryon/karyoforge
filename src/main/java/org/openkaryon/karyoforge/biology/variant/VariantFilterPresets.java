package org.openkaryon.karyoforge.biology.variant;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Immutable presets resolve fields without compiling regex or reading source rows in the IDE. */
public final class VariantFilterPresets {
    public static final int MAX_PRESETS = 128, MAX_ALTERNATIVES = 16, MAX_NAME_BYTES = 256, MAX_TOTAL_BYTES = 1024 * 1024;
    public record Preset(String id, String name, List<String> expressions) {
        public Preset {
            if (id == null || id.length() > 80 || !id.matches("[a-z0-9][a-z0-9._-]{0,79}")) throw new IllegalArgumentException("Invalid variant preset identity.");
            if (name == null || name.length() > MAX_NAME_BYTES) throw new IllegalArgumentException("A variant preset needs a name within 256 characters.");name = name.strip();
            if (name.isEmpty() || name.codePoints().anyMatch(Character::isISOControl) || !persistable(name, MAX_NAME_BYTES)) throw new IllegalArgumentException("A variant preset name must fit 256 UTF-8 bytes without control characters.");
            if (expressions == null || expressions.isEmpty() || expressions.size() > MAX_ALTERNATIVES) throw new IllegalArgumentException("A variant preset requires 1 to 16 alternative expressions.");
            for (String expression : expressions) if (!persistable(expression, VariantFilter.MAX_BYTES)) throw new IllegalArgumentException("Preset expressions cannot contain unsupported control characters or exceed 64 KiB of UTF-8.");expressions = List.copyOf(expressions);
        }
    }
    public record Resolution(Preset preset, String expression) {public boolean available() {return expression != null;}}
    private VariantFilterPresets() {}
    static boolean bounded(String value, int bytes) {return value != null && value.length() <= bytes && StandardCharsets.UTF_8.newEncoder().canEncode(value) && value.getBytes(StandardCharsets.UTF_8).length <= bytes;}
    static boolean persistable(String value, int maximum) {
        return bounded(value, maximum) && value.codePoints().allMatch(code -> code == 9 || code == 10 || code == 13 || code >= 0x20 && code <= 0xd7ff || code >= 0xe000 && code <= 0xfffd || code >= 0x10000 && code <= 0x10ffff);
    }
    static int bytes(Preset preset) {int bytes = preset.id().length() + preset.name().getBytes(StandardCharsets.UTF_8).length;for (String expression : preset.expressions()) bytes += expression.getBytes(StandardCharsets.UTF_8).length;return bytes;}
    public static List<Preset> catalog(List<Preset> presets) {
        if (presets == null || presets.size() > MAX_PRESETS) throw new IllegalArgumentException("At most 128 variant presets are supported.");var ids = new HashSet<String>();var names = new HashSet<String>();int used = 0;
        for (var preset : presets) {
            if (preset == null || !ids.add(preset.id()) || !names.add(preset.name())) throw new IllegalArgumentException("Variant preset identities and names must be unique.");int size = bytes(preset);
            if (size > MAX_TOTAL_BYTES - used) throw new IllegalArgumentException("Variant presets exceed their combined 1 MiB text budget.");used += size;
        }return List.copyOf(presets);
    }
    private static Preset preset(String id, String name, String... expressions) {return new Preset(id, name, List.of(expressions));}
    public static List<Preset> defaults() {
        String[] clinvar = {"clinvar_ClinicalSignificance", "CLNSIG", "ClinVar_CLNSIG", "CLIN_SIG"};
        var pathogenic = java.util.Arrays.stream(clinvar).map(name -> name + " in (pathogenic, \"likely pathogenic\")").toList();
        var benign = java.util.Arrays.stream(clinvar).map(name -> "not " + name + " in (benign, \"likely benign\")").toList();
        return List.of(
                preset("gnomad-not-common", "Not common: gnomAD < 5%", "gnomAD_max_AF < 0.05 or gnomAD_max_AF is missing"),
                preset("gnomad-rare", "Rare: gnomAD < 1% or absent", "gnomAD_max_AF < 0.01 or gnomAD_max_AF is missing"),
                preset("impact", "High or moderate impact", "IMPACT in (HIGH, MODERATE)", "Annotation_Impact in (HIGH, MODERATE)"),
                preset("spliceai", "Splicing: SpliceAI ≥ 0.2", "SpliceAI_max >= 0.2"),
                new Preset("clinvar-pathogenic", "ClinVar pathogenic or likely pathogenic", pathogenic),
                new Preset("clinvar-not-benign", "Not benign in ClinVar", benign),
                preset("revel", "REVEL score ≥ 0.644", "REVEL >= 0.644", "REVEL_score >= 0.644"),
                preset("alphamissense", "AlphaMissense score ≥ 0.564", "am_pathogenicity >= 0.564", "AlphaMissense_score >= 0.564", "AlphaMissense >= 0.564"),
                preset("caller-pass", "Passed variant caller filters", "FILTER = PASS"));
    }
    private static Map<String, Integer> columns(List<String> names) {
        if (names.size() > VariantSchema.MAX_COLUMNS) throw new IllegalArgumentException("Variant preset column index is oversized.");var index = new TreeMap<String, Integer>(String.CASE_INSENSITIVE_ORDER);long bytes = 0;
        for (int ordinal = 0; ordinal < names.size(); ordinal++) {String name = names.get(ordinal);if (!bounded(name, VariantSchema.MAX_NAME_BYTES)) throw new IllegalArgumentException("Invalid variant preset column name.");bytes += name.getBytes(StandardCharsets.UTF_8).length;if (bytes > VariantSchema.MAX_NAME_BYTES) throw new IllegalArgumentException("Variant preset column names exceed their shared bound.");index.putIfAbsent(name, ordinal);}return index;
    }
    public static String resolve(Preset preset, VariantSchema schema) {return resolve(preset, columns(schema.columns().stream().map(VariantSchema.Column::name).toList()));}
    public static String resolve(Preset preset, VariantRuntime.Summary summary) {return resolve(preset, columns(summary.columns().stream().map(VariantRuntime.Column::name).toList()));}
    public static List<Resolution> resolveAll(List<Preset> presets, VariantRuntime.Summary summary) {
        var bounded = catalog(presets);var index = columns(summary.columns().stream().map(VariantRuntime.Column::name).toList());return bounded.stream().map(preset -> new Resolution(preset, resolve(preset, index))).toList();
    }
    private static String resolve(Preset preset, Map<String, Integer> index) {
        for (String expression : preset.expressions()) try {
            var parsed = VariantFilter.parse(expression);boolean found = true;
            for (String column : VariantFilter.columns(parsed)) if (VariantFilter.columnIndex(column, name -> index.getOrDefault(name, -1)) < 0) {found = false;break;}
            if (found) return expression;
        }catch (VariantFilter.SyntaxError invalid) { /* Invalid saved alternatives do not hide later usable alternatives. */ }
        return null;
    }
    /** Checkbox selections and the free condition are joined with AND, preserving each part's precedence. */
    public static String combine(List<Resolution> selected, String condition) throws VariantFilter.SyntaxError {
        if (selected == null || selected.size() > MAX_PRESETS) throw new IllegalArgumentException("Too many selected variant presets.");if (condition == null) condition = "";VariantFilter.parse(condition);var parts = new ArrayList<String>();
        for (var resolution : selected) if (resolution.available()) {VariantFilter.parse(resolution.expression());parts.add(resolution.expression());}
        if (!condition.isBlank()) parts.add(condition.strip());if (parts.isEmpty()) return "";long bytes = 0;
        for (String part : parts) bytes += part.getBytes(StandardCharsets.UTF_8).length + (parts.size() == 1 ? 0 : 2);bytes += Math.max(0, parts.size() - 1) * 5L;
        if (bytes > VariantFilter.MAX_BYTES) throw new VariantFilter.SyntaxError("The combined variant filter exceeds 64 KiB of UTF-8.", 0);
        String expression = parts.size() == 1 ? parts.getFirst() : String.join(" and ", parts.stream().map(part -> "(" + part + ")").toList());VariantFilter.parse(expression);return expression;
    }
}
