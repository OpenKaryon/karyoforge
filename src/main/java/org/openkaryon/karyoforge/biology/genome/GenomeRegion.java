package org.openkaryon.karyoforge.biology.genome;

/** Explicit user loci use 1-based inclusive coordinates. */
public record GenomeRegion(String contig, int start, int end) {
    public static final int MAX_SPAN = 1_000_000;
    public GenomeRegion {
        if (contig == null || contig.isBlank() || contig.length() > 256 || !java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(contig) || contig.chars().anyMatch(value -> value == 0 || Character.isWhitespace(value))
                || start < 1 || end < start || (long) end - start + 1 > MAX_SPAN) {
            throw new IllegalArgumentException("Use contig:start-end with 1-based inclusive coordinates and at most 1,000,000 bases.");
        }
    }
    public int length() { return end - start + 1; }
    public static GenomeRegion parse(String value) {
        String text = value == null ? "" : value.trim();
        int colon = text.lastIndexOf(':'), dash = text.lastIndexOf('-');
        if (colon < 1 || dash <= colon) throw new IllegalArgumentException("Use contig:start-end (1-based inclusive).");
        try {
            return new GenomeRegion(text.substring(0, colon), Integer.parseInt(text.substring(colon + 1, dash).replace(",", "")), Integer.parseInt(text.substring(dash + 1).replace(",", "")));
        } catch (NumberFormatException invalid) { throw new IllegalArgumentException("Locus coordinates must be positive 32-bit integers.", invalid); }
    }
    public GenomeRegion zoom(double factor) {
        if (!(factor > 0) || !Double.isFinite(factor)) throw new IllegalArgumentException("Invalid locus zoom factor.");
        long span = Math.max(1, Math.min(MAX_SPAN, Math.round(length() * factor)));
        long center = ((long) start + end) / 2;
        long first = Math.max(1, center - (span - 1) / 2);
        if (first + span - 1 > Integer.MAX_VALUE) first = Integer.MAX_VALUE - span + 1;
        return new GenomeRegion(contig, (int) first, (int) (first + span - 1));
    }
    @Override public String toString() { return contig + ":" + start + "-" + end; }
}
