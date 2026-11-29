package org.openkaryon.karyoforge.biology.variant;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Immutable annotation declarations in original order; metadata never resolves another source. */
public record VariantHeader(List<String> lines, Map<String, Field> info, Map<String, Field> format,
                            List<String> samples, Map<String, List<String>> packed) {
    public static final int MAX_BYTES = 2 * 1024 * 1024, MAX_FIELDS = 4096;
    private static final List<String> FIXED = List.of("#CHROM", "POS", "ID", "REF", "ALT", "QUAL", "FILTER", "INFO");
    private static final Pattern FORMAT = Pattern.compile("(?i)Format:\\s*'?([^'\"]*\\|[^'\"]*?)\\s*'?$"), QUOTED = Pattern.compile("'([^']*\\|[^']*)'");
    public record Field(String id, String number, String type, String description) {
        public boolean numeric() { return type.equalsIgnoreCase("Integer") || type.equalsIgnoreCase("Float"); }
        public boolean flag() { return type.equalsIgnoreCase("Flag"); }
    }
    public VariantHeader {
        lines = List.copyOf(lines); info = Collections.unmodifiableMap(new LinkedHashMap<>(info)); format = Collections.unmodifiableMap(new LinkedHashMap<>(format)); samples = List.copyOf(samples);
        var copy = new LinkedHashMap<String, List<String>>();packed.forEach((key, names) -> copy.put(key, List.copyOf(names)));packed = Collections.unmodifiableMap(copy);
    }
    public static VariantHeader parse(List<String> lines) throws IOException {
        if (lines.size() > 100_000) throw new IOException("VCF header exceeds 100,000 lines.");
        long bytes = 0;
        for (String line : lines) { bytes += checkedBytes(line, MAX_BYTES, "VCF header") + 1L;if (bytes > MAX_BYTES) throw new IOException("VCF header exceeds 2 MiB."); }
        if (lines.isEmpty() || !lines.getFirst().startsWith("##fileformat=VCFv4.")) throw new IOException("VCF must start with its fileformat declaration.");
        var info = new LinkedHashMap<String, Field>();var format = new LinkedHashMap<String, Field>();
        for (int index = 1; index < lines.size() - 1; index++) {
            String line = lines.get(index); if (!line.startsWith("##")) throw new IOException("Unexpected line before the VCF column header.");
            boolean isInfo = line.startsWith("##INFO=<"), isFormat = line.startsWith("##FORMAT=<"); if (!isInfo && !isFormat) continue;
            if (!line.endsWith(">")) throw new IOException("Unclosed VCF INFO/FORMAT declaration.");
            var attributes = attributes(line.substring(line.indexOf('<') + 1, line.length() - 1));String id = attributes.get("ID");
            if (id == null || id.isBlank() || id.chars().anyMatch(c -> Character.isWhitespace(c) || ",;=<>".indexOf(c) >= 0)) throw new IOException("Invalid VCF field identifier.");
            var field = new Field(id, attributes.getOrDefault("Number", "."), attributes.getOrDefault("Type", "String"), attributes.getOrDefault("Description", ""));
            (isInfo ? info : format).put(id, field); if (info.size() + format.size() > MAX_FIELDS) throw new IOException("VCF declarations exceed 4,096 fields.");
        }
        String[] columns = lines.getLast().split("\t", -1);
        if (columns.length < 8 || !List.of(columns).subList(0, 8).equals(FIXED) || columns.length == 9 || columns.length > 8 && !columns[8].equals("FORMAT")) throw new IOException("VCF requires its eight standard columns and consistent FORMAT/sample columns.");
        var samples = new ArrayList<String>();var names = new java.util.HashSet<String>();
        for (int index = 9; index < columns.length; index++) {String name = columns[index];if (name.isBlank() || !names.add(name)) throw new IOException("VCF sample names must be nonempty and unique.");samples.add(name);}
        var packed = new LinkedHashMap<String, List<String>>();
        for (var field : info.values()) if (!field.numeric() && !field.flag()) {var fields = subfields(field.description());if (fields.size() > 1) packed.put(field.id(), fields);}
        return new VariantHeader(lines, info, format, samples, packed);
    }
    private static Map<String, String> attributes(String body) throws IOException {
        var result = new LinkedHashMap<String, String>();int index = 0;
        while (index < body.length()) {
            int equal = body.indexOf('=', index);if (equal < 0) throw new IOException("Malformed VCF declaration attribute.");
            String key = body.substring(index, equal).trim();if (key.isEmpty()) throw new IOException("Empty VCF declaration attribute.");index = equal + 1;var value = new StringBuilder();
            if (index < body.length() && body.charAt(index) == '"') {
                boolean closed = false; index++;
                while (index < body.length()) {
                    char next = body.charAt(index++);if (next == '"') {closed = true;break;}
                    if (next == '\\' && index < body.length() && (body.charAt(index) == '\\' || body.charAt(index) == '"')) next = body.charAt(index++);value.append(next);
                }
                if (!closed) throw new IOException("Unclosed quoted VCF declaration value.");
                while (index < body.length() && body.charAt(index) == ' ') index++;
                if (index < body.length() && body.charAt(index) != ',') throw new IOException("Unexpected text after a VCF declaration value.");
            } else {int end = body.indexOf(',', index);if (end < 0) end = body.length();value.append(body, index, end);index = end;}
            if (result.putIfAbsent(key, value.toString()) != null) throw new IOException("Repeated VCF declaration attribute: " + key);index++;
        }
        return result;
    }
    static List<String> subfields(String description) throws IOException {
        var match = FORMAT.matcher(description);String text = match.find() ? match.group(1) : null;
        if (text == null) {match = QUOTED.matcher(description);if (match.find()) text = match.group(1);}
        if (text == null) return List.of();
        int count = 1;for (int index = 0; index < text.length(); index++) if (text.charAt(index) == '|' && ++count > MAX_FIELDS) throw new IOException("Packed VCF declaration exceeds 4,096 subfields.");
        String[] fields = text.split("\\|", -1);
        var names = new ArrayList<String>();for (String field : fields) {field = field.trim();if (field.isEmpty()) return List.of();names.add(field);}return List.copyOf(names);
    }
    public String transcriptAnnotation() {
        for (String preferred : List.of("CSQ", "ANN", "BCSQ", "vep")) if (packed.containsKey(preferred)) return preferred;
        for (var field : packed.entrySet()) if (field.getValue().stream().map(name -> name.toLowerCase(Locale.ROOT)).anyMatch(name -> name.equals("consequence") || name.equals("annotation_impact"))) return field.getKey();return null;
    }
    static int checkedBytes(String value, int limit, String label) throws IOException {
        long bytes = 0;
        for (int index = 0; index < value.length(); index++) {
            char code = value.charAt(index);if (code == 0 || code == '\r' || code == '\n') throw new IOException(label + " contains a NUL or embedded line ending.");
            if (Character.isHighSurrogate(code)) {if (++index >= value.length() || !Character.isLowSurrogate(value.charAt(index))) throw new IOException(label + " contains invalid Unicode.");bytes += 4;}
            else if (Character.isLowSurrogate(code)) throw new IOException(label + " contains invalid Unicode.");
            else bytes += code < 128 ? 1 : code < 2048 ? 2 : 3;
            if (bytes > limit) throw new IOException(label + " exceeds " + limit + " UTF-8 bytes.");
        }
        return (int) bytes;
    }
}
