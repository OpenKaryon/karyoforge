package org.openkaryon.karyoforge.data.preview;

import java.util.Locale;

/** Filename-only format recognition; it never reads file contents in editor acceptance. */
public final class PreviewFiles {
    private PreviewFiles() {}
    public static boolean compressed(String name) { return suffix(name) != null; }
    public static String sourceName(String name) {
        String suffix = suffix(name);
        return suffix == null ? name : name.substring(0, name.length() - suffix.length());
    }
    public static String extension(String name) {
        String source = sourceName(name);
        int dot = source.lastIndexOf('.');
        return dot < 0 ? "" : source.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
    private static String suffix(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        for (String suffix : new String[]{".gz", ".bgz", ".bgzip"}) if (lower.endsWith(suffix)) return suffix;
        return null;
    }
}
