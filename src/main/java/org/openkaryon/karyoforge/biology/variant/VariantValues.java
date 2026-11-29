package org.openkaryon.karyoforge.biology.variant;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Shared annotation values; source strings remain available independently of display decoding. */
public final class VariantValues {
    private VariantValues() {}
    public static boolean missing(String value) { return value == null || value.isEmpty() || value.equals("."); }

    /** Decode one percent-encoded UTF-8 run once; malformed runs and a literal plus stay literal. */
    public static String decode(String value) {
        if (value == null || value.indexOf('%') < 0) return value;
        var result = new StringBuilder(value.length());
        for (int index = 0; index < value.length();) {
            int start = index;
            while (index + 2 < value.length() && value.charAt(index) == '%'
                    && Character.digit(value.charAt(index + 1), 16) >= 0 && Character.digit(value.charAt(index + 2), 16) >= 0) index += 3;
            if (index == start) { result.append(value.charAt(index++)); continue; }
            byte[] bytes = new byte[(index - start) / 3];
            for (int offset = 0; offset < bytes.length; offset++) bytes[offset] = (byte) ((Character.digit(value.charAt(start + offset * 3 + 1), 16) << 4) | Character.digit(value.charAt(start + offset * 3 + 2), 16));
            try { result.append(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes))); }
            catch (CharacterCodingException invalid) { result.append(value, start, index); }
        }
        return result.toString();
    }

    /** Largest usable numeric term, including VCF's case-insensitive infinity spelling. */
    public static double number(String value) {
        if (missing(value)) return Double.NaN;
        double maximum = Double.NaN;
        for (int start = 0, end = 0; end <= value.length(); end++) {
            if (end < value.length() && value.charAt(end) != ',' && value.charAt(end) != '&') continue;
            String term = value.substring(start, end).trim(); start = end + 1;
            int open = term.lastIndexOf('(');
            if (open > 0 && term.endsWith(")")) term = term.substring(open + 1, term.length() - 1).trim();
            double parsed = scalar(term);
            if (!Double.isNaN(parsed) && (Double.isNaN(maximum) || parsed > maximum)) maximum = parsed;
        }
        return maximum;
    }
    static double scalar(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "inf", "+inf", "infinity", "+infinity" -> Double.POSITIVE_INFINITY;
            case "-inf", "-infinity" -> Double.NEGATIVE_INFINITY;
            case "nan", "+nan", "-nan" -> Double.NaN;
            default -> { try { yield Double.parseDouble(value); } catch (NumberFormatException invalid) { yield Double.NaN; } }
        };
    }
    static boolean numeric(String value) {
        if (missing(value)) return false;
        for (int start = 0, end = 0; end <= value.length(); end++) {
            if (end < value.length() && value.charAt(end) != ',' && value.charAt(end) != '&') continue;
            String term = value.substring(start, end).trim(); start = end + 1;
            if (missing(term)) continue;
            if (Double.isNaN(scalar(term)) && !term.matches("(?i)[+-]?nan")) return false;
        }
        return true;
    }
    static boolean labelled(String value) {
        if (missing(value)) return false;
        for (int start = 0, end = 0; end <= value.length(); end++) {
            if (end < value.length() && value.charAt(end) != '&') continue;
            String term = value.substring(start, end);start = end + 1;
            int open = term.lastIndexOf('(');
            if (open <= 0 || !term.endsWith(")") || Double.isNaN(scalar(term.substring(open + 1, term.length() - 1).trim()))) return false;
        }
        return true;
    }
    static String label(String value) {
        if (missing(value)) return null;
        var labels = new StringBuilder();
        for (int start = 0, end = 0; end <= value.length(); end++) {
            if (end < value.length() && value.charAt(end) != '&') continue;
            String term = value.substring(start, end);if (start > 0) labels.append('&');start = end + 1;
            int open = term.lastIndexOf('(');labels.append(open > 0 && term.endsWith(")") ? term.substring(0, open) : term);
        }
        return labels.toString();
    }
    static String format(double value) {
        if (Double.isNaN(value)) return null;
        return Double.isFinite(value) && value == Math.rint(value) && Math.abs(value) < 1e15 ? Long.toString((long) value) : Double.toString(value);
    }
    public static String normalized(String value) { return value.trim().replace('_', ' ').toLowerCase(Locale.ROOT); }
    static String separators(String column) {
        String name = column.toLowerCase(Locale.ROOT);
        if (name.equals("filter")) return ";";
        return name.contains("clnsig") || name.contains("clinicalsignificance") || name.contains("clinical_significance") || name.endsWith("clin_sig") ? "&/,|;" : "&,";
    }
    static List<String> terms(String value, String separators) {
        if (missing(value)) return List.of();
        var terms = new ArrayList<String>();
        for (int start = 0, end = 0; end <= value.length(); end++) {
            if (end < value.length() && separators.indexOf(value.charAt(end)) < 0) continue;
            String term = value.substring(start, end).trim(); start = end + 1; if (!missing(term)) terms.add(term);
        }
        return List.copyOf(terms);
    }
}
