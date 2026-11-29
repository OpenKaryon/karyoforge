package org.openkaryon.karyoforge.biology.variant;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Dynamic annotation columns with streaming type inference and source-specific transcript selection. */
public final class VariantSchema {
    public static final int SNIFF_ROWS = 20_000, MAX_SAMPLES = 16, MAX_COLUMNS = 4096, MAX_NAME_BYTES = 4 * 1024 * 1024;
    public enum Kind { NUMBER, TEXT }
    public record Column(String name, Kind kind, String description, boolean derived) {}
    public record Row(String[] values, String note) {
        public Row { values = values.clone(); }
        @Override public String[] values() { return values.clone(); }
    }
    private enum Origin { FIXED, TRANSCRIPT, PACKED, INFO, SAMPLE }
    private enum Calculation { SCORE, MAXIMUM, ZYGOSITY, VAF }
    private record Field(Column column, Kind hint, Origin origin, String key, int index, boolean flag) {}
    private record Derived(Column column, Calculation calculation, int[] sources) {}
    private static final class Names extends HashSet<String> { private int bytes; }
    private static final Pattern GNOMAD = Pattern.compile("(?i).*gnomad.*(?:^|[_.])af(?:[_.].*)?$"), SPLICE = Pattern.compile("(?i).*spliceai.*ds_(?:ag|al|dg|dl)$");
    private final VariantHeader header;
    private final String transcript;
    private final List<Field> fields;
    private final List<Derived> derived;
    private final List<Column> columns;
    private final boolean[] undecided, labelled;
    private VariantSchema(VariantHeader header, List<Field> fields, List<Derived> derived, List<Column> columns, boolean[] undecided, boolean[] labelled) {
        this.header = header;this.transcript = header.transcriptAnnotation();this.fields = List.copyOf(fields);this.derived = List.copyOf(derived);this.columns = List.copyOf(columns);this.undecided = undecided.clone();this.labelled = labelled.clone();
    }
    public VariantHeader header() { return header; }
    public List<Column> columns() { return columns; }
    public String transcriptField() { return transcript; }
    public int indexOf(String name) { for (int index = 0; index < columns.size(); index++) if (columns.get(index).name().equalsIgnoreCase(name)) return index;return -1; }
    public boolean undecided(int column) { return undecided[column]; }
    public String warning() {
        if (transcript == null) return null;
        return VariantRecord.index(header.packed().get(transcript), "MANE_SELECT", "MANE", "CANONICAL", "PICK") < 0 ? transcript + " has no MANE, CANONICAL or PICK field; the first transcript is shown." : null;
    }
    public record InferenceState(int rows, long[] present, long[] numbers, long[] scores) {
        public InferenceState { present = present.clone();numbers = numbers.clone();scores = scores.clone(); }
        @Override public long[] present() { return present.clone(); }
        @Override public long[] numbers() { return numbers.clone(); }
        @Override public long[] scores() { return scores.clone(); }
    }
    public static Inference restore(VariantHeader header, InferenceState state) throws IOException {
        var inference = new Inference(header);long[] present = state.present(), numbers = state.numbers(), scores = state.scores();
        if (state.rows() < 0 || state.rows() > SNIFF_ROWS || present.length != inference.present.length || numbers.length != present.length || scores.length != present.length) throw new IOException("Invalid annotation inference state shape.");
        for (int index = 0; index < present.length; index++) {
            if (present[index] < 0 || present[index] > state.rows() || numbers[index] < 0 || scores[index] < 0 || numbers[index] > present[index] || scores[index] > present[index] - numbers[index]) throw new IOException("Invalid annotation inference counters.");
        }
        System.arraycopy(present, 0, inference.present, 0, present.length);System.arraycopy(numbers, 0, inference.numbers, 0, numbers.length);System.arraycopy(scores, 0, inference.scores, 0, scores.length);inference.rows = state.rows();return inference;
    }
    public static Inference inference(VariantHeader header) throws IOException { return new Inference(header); }
    public static VariantSchema build(VariantHeader header, Iterable<String> sample, Runnable cancellation) throws IOException {
        var inference = inference(header);var rows = sample.iterator();while (inference.rows() < SNIFF_ROWS && rows.hasNext()) inference.accept(rows.next(), cancellation);return inference.finish();
    }
    public Row parse(String text, Runnable cancellation) throws IOException {
        var source = new VariantRecord(text, header, transcript, cancellation);String[] values = new String[columns.size()];
        for (int index = 0; index < fields.size(); index++) {cancellation.run();String value = source(source, fields.get(index), cancellation);values[index] = labelled[index] ? VariantValues.label(value) : value;}
        for (int index = 0; index < derived.size(); index++) {cancellation.run();values[fields.size() + index] = calculate(source, derived.get(index), values, cancellation);}
        return new Row(values, source.note);
    }
    public String value(String text, int column, Runnable cancellation) throws IOException {
        if (column < 0 || column >= columns.size()) throw new IndexOutOfBoundsException(column);
        if (column >= fields.size()) return parse(text, cancellation).values()[column];
        String value = source(new VariantRecord(text, header, transcript, cancellation), fields.get(column), cancellation);return labelled[column] ? VariantValues.label(value) : value;
    }
    private String source(VariantRecord source, Field field, Runnable cancellation) throws IOException {
        return switch (field.origin()) {
            case FIXED -> source.fixed(field.index());
            case TRANSCRIPT -> source.transcript == null || field.index() >= source.transcript.length ? null : VariantRecord.decoded(source.transcript[field.index()]);
            case PACKED -> source.packed(header, field.key(), field.index(), cancellation);
            case INFO -> field.flag() ? source.hasInfo(field.key()) ? "true" : null : source.info(field.key());
            case SAMPLE -> source.sample(field.index(), field.key());
        };
    }
    private String calculate(VariantRecord source, Derived derived, String[] values, Runnable cancellation) throws IOException {
        int first = derived.sources()[0];
        return switch (derived.calculation()) {
            case SCORE -> VariantValues.format(VariantValues.number(source(source, fields.get(first), cancellation)));
            case ZYGOSITY -> zygosity(values[first]);
            case VAF -> fraction(values[first]);
            case MAXIMUM -> {
                double best = Double.NaN;String winner = null;
                for (int index : derived.sources()) {double number = VariantValues.number(values[index]);if (!Double.isNaN(number) && (Double.isNaN(best) || number > best)) {best = number;winner = values[index];}}
                yield winner == null ? null : winner.indexOf(',') < 0 && winner.indexOf('&') < 0 ? winner : VariantValues.format(best);
            }
        };
    }
    /** Resolve columns left empty during inference, retaining identical extraction and derived-column positions. */
    public VariantSchema resolved(Kind[] kinds) {
        if (kinds.length != columns.size()) throw new IllegalArgumentException("Resolved kinds must match every annotation column.");
        var resolved = new ArrayList<Column>();for (int index = 0; index < kinds.length; index++) {var column = columns.get(index);resolved.add(new Column(column.name(), java.util.Objects.requireNonNull(kinds[index]), column.description(), column.derived()));}
        return new VariantSchema(header, fields, derived, resolved, new boolean[kinds.length], labelled);
    }
    public static final class Inference {
        private final VariantSchema probe;
        private final long[] present, numbers, scores;
        private int rows;
        private Inference(VariantHeader header) throws IOException {
            List<Field> fields = catalog(header);probe = new VariantSchema(header, fields, List.of(), fields.stream().map(Field::column).toList(), new boolean[fields.size()], new boolean[fields.size()]);
            present = new long[fields.size()];numbers = new long[fields.size()];scores = new long[fields.size()];
        }
        public int rows() { return rows; }
        public InferenceState state() { return new InferenceState(rows, present, numbers, scores); }
        public void accept(String text, Runnable cancellation) throws IOException {
            if (rows == SNIFF_ROWS) throw new IllegalStateException("Annotation type inference is limited to 20,000 rows.");
            var source = new VariantRecord(text, probe.header, probe.transcript, cancellation);
            int[] observed = new int[present.length];
            for (int index = 0; index < present.length; index++) {
                cancellation.run();String value = probe.source(source, probe.fields.get(index), cancellation);if (VariantValues.missing(value)) continue;
                observed[index] = 1;if (VariantValues.numeric(value)) observed[index] |= 2;else if (VariantValues.labelled(value)) observed[index] |= 4;
            }
            cancellation.run();for (int index = 0; index < observed.length; index++) {if ((observed[index] & 1) != 0) present[index]++;if ((observed[index] & 2) != 0) numbers[index]++;if ((observed[index] & 4) != 0) scores[index]++;}
            rows++;
        }
        public VariantSchema finish() throws IOException {
            var columns = new ArrayList<Column>();boolean[] unknown = new boolean[present.length], labelled = new boolean[present.length];var names = new Names();
            for (int index = 0; index < present.length; index++) {
                var field = probe.fields.get(index);Kind kind = field.hint();
                if (kind == null) {unknown[index] = present[index] == 0;kind = present[index] > 0 && present[index] == numbers[index] ? Kind.NUMBER : Kind.TEXT;}
                labelled[index] = kind == Kind.TEXT && scores[index] > 0 && scores[index] + numbers[index] == present[index];
                columns.add(new Column(field.column().name(), kind, field.column().description(), false));unique(names, field.column().name());
            }
            var derived = new ArrayList<Derived>();
            for (int index = 0; index < labelled.length; index++) if (labelled[index]) add(derived, names, columns.get(index).name() + "_score", Kind.NUMBER, "Numeric score of the source label(score) annotation.", Calculation.SCORE, index);
            maximum(derived, names, columns, unknown, GNOMAD, "gnomAD_max_AF", "Largest gnomAD allele frequency; absent values stay missing.");
            maximum(derived, names, columns, unknown, SPLICE, "SpliceAI_max", "Largest SpliceAI delta score for the selected transcript's gene.");
            for (int index = 0; index < probe.fields.size(); index++) {
                var field = probe.fields.get(index);if (field.origin() != Origin.SAMPLE) continue;
                if (field.key().equals("GT")) add(derived, names, probe.header.samples().get(field.index()) + ":Zygosity", Kind.TEXT, "Genotype call state: ref, het, hom, hemi or partial.", Calculation.ZYGOSITY, index);
                if (field.key().equals("AD")) add(derived, names, probe.header.samples().get(field.index()) + ":VAF", Kind.NUMBER, "Summed alternate AD divided by complete nonnegative total AD.", Calculation.VAF, index);
            }
            if (columns.size() + derived.size() > MAX_COLUMNS) throw new IOException("Annotation schema exceeds 4,096 columns.");
            columns.addAll(derived.stream().map(Derived::column).toList());return new VariantSchema(probe.header, probe.fields, derived, columns, java.util.Arrays.copyOf(unknown, columns.size()), labelled);
        }
    }
    private static void maximum(List<Derived> derived, Names names, List<Column> columns, boolean[] unknown, Pattern pattern, String name, String description) throws IOException {
        int[] sources = java.util.stream.IntStream.range(0, columns.size()).filter(index -> pattern.matcher(columns.get(index).name()).matches() && (columns.get(index).kind() == Kind.NUMBER || unknown[index])).toArray();
        if (sources.length > 0) add(derived, names, name, Kind.NUMBER, description, Calculation.MAXIMUM, sources);
    }
    private static void add(List<Derived> derived, Names names, String name, Kind kind, String description, Calculation calculation, int... sources) throws IOException {derived.add(new Derived(new Column(unique(names, name), kind, description, true), calculation, sources));}
    private static List<Field> catalog(VariantHeader header) throws IOException {
        var fields = new ArrayList<Field>();var names = new Names();
        String[] fixed = {"CHROM", "POS", "ID", "REF", "ALT", "QUAL", "FILTER"};
        for (int index = 0; index < fixed.length; index++) field(fields, names, fixed[index], index == 1 || index == 5 ? Kind.NUMBER : Kind.TEXT, "VCF " + fixed[index] + " column.", Origin.FIXED, null, index, false);
        String transcript = header.transcriptAnnotation();
        for (var annotation : header.packed().entrySet()) if (annotation.getKey().equals(transcript)) for (int index = 0; index < annotation.getValue().size(); index++) field(fields, names, annotation.getValue().get(index), null, annotation.getKey() + " selected transcript field.", Origin.TRANSCRIPT, transcript, index, false);
        for (var annotation : header.packed().entrySet()) if (!annotation.getKey().equals(transcript)) for (int index = 0; index < annotation.getValue().size(); index++) field(fields, names, annotation.getKey() + "_" + annotation.getValue().get(index), null, annotation.getKey() + " packed annotation field.", Origin.PACKED, annotation.getKey(), index, false);
        for (var info : header.info().values()) {
            if (header.packed().containsKey(info.id())) continue;
            String name = names.contains(info.id().toLowerCase(Locale.ROOT)) ? "INFO/" + info.id() : info.id();
            field(fields, names, name, info.numeric() ? Kind.NUMBER : info.flag() ? Kind.TEXT : null, info.description(), Origin.INFO, info.id(), 0, info.flag());
        }
        for (int sample = 0; sample < Math.min(MAX_SAMPLES, header.samples().size()); sample++) for (String key : List.of("GT", "DP", "GQ", "AD", "AF")) {
            var format = header.format().get(key);if (format != null) field(fields, names, header.samples().get(sample) + ":" + key, key.equals("DP") || key.equals("GQ") ? Kind.NUMBER : key.equals("AF") ? null : Kind.TEXT, format.description(), Origin.SAMPLE, key, sample, false);
        }
        return List.copyOf(fields);
    }
    private static void field(List<Field> fields, Names names, String name, Kind hint, String description, Origin origin, String key, int index, boolean flag) throws IOException {
        if (fields.size() == MAX_COLUMNS) throw new IOException("Annotation schema exceeds 4,096 columns.");fields.add(new Field(new Column(unique(names, name), hint == null ? Kind.TEXT : hint, description, false), hint, origin, key, index, flag));
    }
    private static String unique(Names names, String base) throws IOException {
        String value = base;int suffix = 1;while (!names.add(value.toLowerCase(Locale.ROOT))) value = base + "_" + (++suffix);
        int bytes = VariantHeader.checkedBytes(value, MAX_NAME_BYTES, "Annotation column name");
        if (bytes > MAX_NAME_BYTES - names.bytes) throw new IOException("Annotation column names exceed their combined 4 MiB bound.");names.bytes += bytes;return value;
    }
    static String zygosity(String genotype) {
        if (VariantValues.missing(genotype)) return null;int ploidy = 0, first = -1;boolean missing = false, different = false;
        for (int start = 0, end = 0; end <= genotype.length(); end++) {
            if (end < genotype.length() && genotype.charAt(end) != '/' && genotype.charAt(end) != '|') continue;
            ploidy++;if (end == start) return null;
            if (end == start + 1 && genotype.charAt(start) == '.') missing = true;
            else {
                int allele;try {allele = Integer.parseInt(genotype, start, end, 10);} catch (NumberFormatException invalid) {return null;}
                if (allele < 0) return null;if (first < 0) first = allele;else if (first != allele) different = true;
            }
            start = end + 1;
        }
        if (first < 0) return null;if (ploidy == 1) return first == 0 ? "ref" : "hemi";
        if (different) return "het";if (missing) return first == 0 ? null : "partial";return first == 0 ? "ref" : "hom";
    }
    static String fraction(String depths) {
        if (VariantValues.missing(depths)) return null;double total = 0, alternate = 0;int count = 0;
        for (int start = 0, end = 0; end <= depths.length(); end++) {
            if (end < depths.length() && depths.charAt(end) != ',') continue;
            double value = VariantValues.scalar(depths.substring(start, end).trim());start = end + 1;if (!Double.isFinite(value) || value < 0) return null;total += value;if (count++ > 0) alternate += value;
        }
        if (count < 2) return null;
        return total <= 0 || !Double.isFinite(total) ? null : VariantValues.format(Math.round(alternate / total * 10_000) / 10_000.0);
    }
}
