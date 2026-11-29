package org.openkaryon.karyoforge.biology.variant;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** One bounded source row; split delimiters before interpreting percent escapes. */
final class VariantRecord {
    static final int MAX_BYTES = 16 * 1024 * 1024, MAX_PARTS = 65_536;
    private final String[] fields;
    private final Map<String, String> info = new LinkedHashMap<>();
    private final Map<String, String[]> packed = new HashMap<>();
    private final String[] format;
    private final String[][] samples;
    private int parts;
    final String[] transcript;
    final String note;
    private final String gene;

    VariantRecord(String text, VariantHeader header, String transcriptField, Runnable cancellation) throws IOException {
        cancellation.run();VariantHeader.checkedBytes(text, MAX_BYTES, "VCF row");
        var selected = new ArrayList<String>();int columns = 0;
        for (int start = 0, end = 0; end <= text.length(); end++) {
            if (end < text.length() && text.charAt(end) != '\t') continue;
            if (columns < 9 + VariantSchema.MAX_SAMPLES) selected.add(text.substring(start, end));start = end + 1;columns++;
            if ((columns & 4095) == 0) cancellation.run();
        }
        int expected = header.samples().isEmpty() ? 8 : 9 + header.samples().size();
        if (columns != expected) throw new IOException("VCF row has " + columns + " columns; header requires " + expected + ".");
        fields = selected.toArray(String[]::new);
        if (!fields[7].equals(".")) for (String item : split(fields[7], ';')) {
            int equal = item.indexOf('=');String key = equal < 0 ? item : item.substring(0, equal);
            if (key.isEmpty() || info.putIfAbsent(key, equal < 0 ? "true" : item.substring(equal + 1)) != null) throw new IOException("Empty or repeated VCF INFO key.");
        }
        format = fields.length > 8 ? split(fields[8], ':') : new String[0];
        samples = new String[Math.min(header.samples().size(), VariantSchema.MAX_SAMPLES)][];
        for (int sample = 0; sample < samples.length; sample++) samples[sample] = split(fields[9 + sample], ':');
        String[] chosen = null;String explanation = null;
        if (transcriptField != null && !VariantValues.missing(info.get(transcriptField))) {
            String[] entries = split(info.get(transcriptField), ',');var annotations = new ArrayList<String[]>();
            for (String entry : entries) {cancellation.run();annotations.add(split(entry, '|'));}
            var names = header.packed().get(transcriptField);int selectedEntry = 0;String rule = null;
            choose: for (String preference : List.of("MANE_SELECT", "MANE", "CANONICAL", "PICK")) {
                int field = index(names, preference);if (field < 0) continue;
                for (int entry = 0; entry < annotations.size(); entry++) {
                    String[] values = annotations.get(entry);if (field >= values.length || VariantValues.missing(values[field])) continue;
                    if (preference.equals("CANONICAL") && !values[field].equalsIgnoreCase("YES") || preference.equals("PICK") && !values[field].equals("1")) continue;
                    selectedEntry = entry;rule = preference;break choose;
                }
            }
            chosen = annotations.get(selectedEntry);
            if (entries.length > 1) explanation = transcriptField + ": transcript " + (selectedEntry + 1) + " of " + entries.length
                    + (rule == null ? " (none is marked MANE or canonical; the first is shown)" : " (" + rule + ")");
        }
        transcript = chosen;note = explanation;
        int symbol = transcriptField == null ? -1 : index(header.packed().get(transcriptField), "SYMBOL", "Gene_Name");
        gene = chosen != null && symbol >= 0 && symbol < chosen.length ? chosen[symbol] : null;
        cancellation.run();
    }
    String fixed(int index) { return missing(fields[index]); }
    String info(String key) { return decoded(info.get(key)); }
    boolean hasInfo(String key) { return info.containsKey(key); }
    String sample(int sample, String key) {
        for (int index = 0; index < format.length && index < samples[sample].length; index++) if (format[index].equals(key)) return decoded(samples[sample][index]);return null;
    }
    String packed(VariantHeader header, String key, int subfield, Runnable cancellation) throws IOException {
        if (!packed.containsKey(key)) {
            String raw = info.get(key);String[] values = null;
            if (!VariantValues.missing(raw)) {
                var entries = new ArrayList<String[]>();for (String entry : split(raw, ',')) {cancellation.run();entries.add(split(entry, '|'));}
                if (entries.size() == 1) values = entries.getFirst();
                else {
                    int symbol = index(header.packed().get(key), "SYMBOL", "GENE", "Gene_Name");
                    if (symbol >= 0 && !VariantValues.missing(gene)) for (var entry : entries) if (symbol < entry.length && entry[symbol].equals(gene)) {values = entry;break;}
                    if (values == null) {
                        int width = entries.stream().mapToInt(entry -> entry.length).max().orElse(0);values = new String[width];
                        for (int field = 0; field < width; field++) {
                            var distinct = new LinkedHashSet<String>();for (var entry : entries) if (field < entry.length && !VariantValues.missing(entry[field])) distinct.add(entry[field]);values[field] = String.join("&", distinct);
                        }
                    }
                }
            }
            packed.put(key, values);
        }
        var values = packed.get(key);return values == null || subfield >= values.length ? null : decoded(values[subfield]);
    }
    private String[] split(String text, char delimiter) throws IOException {
        int count = 1;for (int index = 0; index < text.length(); index++) if (text.charAt(index) == delimiter) count++;
        if (count > MAX_PARTS - parts) throw new IOException("VCF row exceeds 65,536 interpreted annotation/sample parts.");parts += count;
        return text.split(delimiter == '|' ? "\\|" : Character.toString(delimiter), -1);
    }
    static int index(List<String> names, String... wanted) {
        for (String name : wanted) for (int index = 0; index < names.size(); index++) if (names.get(index).equalsIgnoreCase(name)) return index;return -1;
    }
    static String missing(String value) { return VariantValues.missing(value) ? null : value; }
    static String decoded(String value) { return missing(value) == null ? null : VariantValues.decode(value); }
}
