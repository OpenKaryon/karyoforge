package org.openkaryon.karyoforge.biology.genome;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** Immutable, bounded result data crosses the decoder boundary before it reaches Swing. */
public record GenomeResult(GenomeRegion region, String access, List<Item> items, List<String> notes,
                           boolean limited, long dataBytes, long indexBytes) {
    public static final int MAX_ITEMS = 2000;
    public static final int MAX_NAME_BYTES = 256;
    public static final int MAX_DETAIL_BYTES = 4096;
    public GenomeResult {
        java.util.Objects.requireNonNull(region);
        bounded(access, MAX_NAME_BYTES);
        if (items.size() > MAX_ITEMS || notes.size() > 64 || dataBytes < 0 || indexBytes < 0) throw new IllegalArgumentException("Invalid genomic result bounds.");
        items = List.copyOf(items); notes = List.copyOf(notes);
        for (String note : notes) bounded(note, MAX_DETAIL_BYTES);
    }
    public record Item(String kind, String name, int start, int end, boolean reverse, String detail) {
        public Item {
            bounded(kind, 32); bounded(name, MAX_NAME_BYTES); bounded(detail, MAX_DETAIL_BYTES);
            if (start < 1 || end < start) throw new IllegalArgumentException("Invalid genomic record coordinates.");
        }
    }
    static void bounded(String value, int bytes) {
        if (value == null || value.length() > bytes || !StandardCharsets.UTF_8.newEncoder().canEncode(value) || value.getBytes(StandardCharsets.UTF_8).length > bytes) throw new IllegalArgumentException("Genomic result text exceeds its UTF-8 bound.");
    }
}
