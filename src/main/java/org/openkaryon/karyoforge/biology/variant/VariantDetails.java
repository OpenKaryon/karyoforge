package org.openkaryon.karyoforge.biology.variant;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Source-row detail pages include hidden non-null fields, with explicit bounded prefixes. */
public final class VariantDetails {
    public static final int MAX_FIELDS = 64, MAX_VALUE_BYTES = 64 * 1024, MAX_NOTE_BYTES = 4096, MAX_TEXT_BYTES = 2 * 1024 * 1024;
    public record Query(int row, int firstColumn) {
        public Query {require(row >= 0 && firstColumn >= 0 && firstColumn <= VariantSchema.MAX_COLUMNS, "Invalid variant detail row or field cursor.");}
    }
    public record Field(int column, String value, boolean clipped) {
        public Field {require(column >= 0 && column < VariantSchema.MAX_COLUMNS && value != null, "Invalid populated variant detail field.");bounded(value, MAX_VALUE_BYTES);}
    }
    public record Page(Query query, int sourceRows, int schemaColumns, int nextColumn, String note, boolean noteClipped, List<Field> fields) {
        public Page {
            java.util.Objects.requireNonNull(query);fields = List.copyOf(fields);
            require(query.row() < sourceRows && schemaColumns >= 0 && schemaColumns <= VariantSchema.MAX_COLUMNS && query.firstColumn() <= schemaColumns && nextColumn >= query.firstColumn() && nextColumn <= Math.min(schemaColumns, query.firstColumn() + MAX_FIELDS) && (query.firstColumn() == schemaColumns || nextColumn > query.firstColumn()) && fields.size() <= MAX_FIELDS, "Invalid bounded variant detail page.");
            require(note != null || !noteClipped, "A missing transcript note cannot be clipped.");if (note != null) bounded(note, MAX_NOTE_BYTES);
            long bytes = VariantWire.bytes(note);int previous = query.firstColumn() - 1;
            for (var field : fields) {require(field.column() > previous && field.column() < nextColumn, "Variant detail fields differ from their schema range.");previous = field.column();bytes += VariantWire.bytes(field.value());}
            require(bytes <= MAX_TEXT_BYTES, "Variant detail page exceeds its combined text limit.");
        }
    }
    private VariantDetails() {}
    private static void require(boolean valid, String message) {if (!valid) throw new IllegalArgumentException(message);}
    private static void bounded(String text, int maximum) {require(java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(text) && VariantWire.bytes(text) <= maximum, "Variant detail text exceeds its UTF-8 limit.");}
    static Page read(VariantStore store, Query query, Runnable cancellation) throws IOException {
        cancellation.run();int size = store.schema().columns().size();if (query.row() >= store.rows() || query.firstColumn() > size) throw new IOException("Variant detail row or field cursor is outside this source.");
        var row = store.row(query.row(), cancellation);String[] values = row.values();var note = VariantWire.prefix(row.note(), MAX_NOTE_BYTES);
        int remaining = MAX_TEXT_BYTES - VariantWire.bytes(note.text()), next = query.firstColumn();var fields = new ArrayList<Field>();
        for (; next < Math.min(size, query.firstColumn() + MAX_FIELDS); next++) {
            cancellation.run();if (values[next] == null) continue;var value = VariantWire.prefix(values[next], MAX_VALUE_BYTES);int bytes = VariantWire.bytes(value.text());if (bytes > remaining) break;
            remaining -= bytes;fields.add(new Field(next, value.text(), value.clipped()));
        }
        cancellation.run();store.checkUnchanged();return new Page(query, store.rows(), size, next, note.text(), note.clipped(), fields);
    }
}
