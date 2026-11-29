package org.openkaryon.karyoforge.biology.variant;

import htsjdk.samtools.util.BlockCompressedOutputStream;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashSet;

/** Complete retained records and model values, streamed into an atomically published local file. */
public final class VariantExport {
    public enum Format { VCF, BGZF, TSV }
    public record Result(int rows, long bytes, String sha256) {
        public Result {if (rows < 0 || bytes < 0 || sha256 == null || !sha256.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid variant export result.");}
    }
    private VariantExport() {}
    /** VCF always follows source order; a .gz suffix selects BGZF rather than ordinary gzip. */
    public static Result vcf(VariantStore store, VariantSelection selection, Path target, long byteBudget, Runnable cancellation) throws IOException {
        check(store, selection, cancellation);store.checkExportTarget(target);
        try (var file = new VariantExportFile(target, byteBudget, cancellation)) {
            boolean compressed = target.getFileName().toString().endsWith(".gz");
            writeVcf(store, selection, file.output(), compressed, cancellation);
            return file.publish(selection.handle().matches(), () -> check(store, selection, cancellation));
        }
    }
    static void writeVcf(VariantStore store, VariantSelection selection, OutputStream output, boolean compressed, Runnable cancellation) throws IOException {
        check(store, selection, cancellation);
        try (var writer = writer(compressed ? new BlockCompressedOutputStream(output, (Path) null, 5, new htsjdk.samtools.util.zip.DeflaterFactory() {
                @Override public java.util.zip.Deflater makeDeflater(int level, boolean nowrap) {return new java.util.zip.Deflater(level, nowrap);}
            }) : output)) {
                for (String line : store.schema().header().lines()) {
                    cancellation.run();
                    if (line.startsWith("#CHROM\t")) {writer.write("##KaryoForgeFilter=\"");writer.write(metadata(selection.handle().expression()));writer.write("\"\n");}
                    writer.write(line);writer.write('\n');
                }
                try (var cursor = selection.cursor(cancellation)) {
                    store.scanLines((row, line) -> {if (cursor.next()) {writer.write(line);writer.write('\n');}}, cancellation);cursor.finish();
                }
            }
    }
    /** Null order exports source order. Column order is explicit and values are never table-clipped. */
    public static Result tsv(VariantStore store, VariantSelection selection, VariantOrder order, int[] columns, Path target, long byteBudget, Runnable cancellation) throws IOException {
        check(store, selection, cancellation);store.checkExportTarget(target);validateColumns(store, columns);
        try (var file = new VariantExportFile(target, byteBudget, cancellation)) {
            writeTsv(store, selection, order, columns, file.output(), cancellation);
            return file.publish(selection.handle().matches(), () -> {check(store, selection, cancellation);if (order != null) order.page(selection.handle().matches(), 0, cancellation);});
        }
    }
    static void validateColumns(VariantStore store, int[] columns) {
        var unique = new HashSet<Integer>();if (columns.length == 0 || columns.length > VariantSchema.MAX_COLUMNS) throw new IllegalArgumentException("Select at least one variant export column.");
        for (int column : columns) if (column < 0 || column >= store.schema().columns().size() || !unique.add(column)) throw new IllegalArgumentException("Variant export columns must be distinct source columns.");
    }
    static void writeTsv(VariantStore store, VariantSelection selection, VariantOrder order, int[] columns, OutputStream output, Runnable cancellation) throws IOException {
        check(store, selection, cancellation);validateColumns(store, columns);final int[] visible = columns.clone();
        if (order != null && !order.handle().selection().equals(selection.handle())) throw new IOException("Variant export order belongs to another selection.");
        try (var writer = writer(output)) {
            String[] names = new String[visible.length];for (int index = 0; index < visible.length; index++) names[index] = store.schema().columns().get(visible[index]).name();cells(writer, names, null, cancellation);
            if (order == null) {
                try (var cursor = selection.cursor(cancellation)) {
                    store.scanLines((row, line) -> {if (cursor.next()) cells(writer, store.schema().parse(line, cancellation).values(), visible, cancellation);}, cancellation);cursor.finish();
                }
            } else order.scan(row -> cells(writer, store.row(row, cancellation).values(), visible, cancellation), cancellation);
        }
        check(store, selection, cancellation);
    }
    private static Writer writer(OutputStream output) {return new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8.newEncoder()), 16 * 1024);}
    private static void cells(Writer writer, String[] values, int[] columns, Runnable cancellation) throws IOException {
        int count = columns == null ? values.length : columns.length;
        for (int index = 0; index < count; index++) {
            cancellation.run();if (index != 0) writer.write('\t');String value = values[columns == null ? index : columns[index]];
            if (value == null) continue;
            // Match the table export convention without allocating replacement copies of long cells.
            int first = 0;for (int offset = 0; offset < value.length(); offset++) if (value.charAt(offset) == '\t' || value.charAt(offset) == '\n') {writer.write(value, first, offset - first);writer.write(' ');first = offset + 1;}
            writer.write(value, first, value.length() - first);
        }
        writer.write('\n');
    }
    private static String metadata(String expression) {return expression.replace("\\", "\\\\").replace("\"", "\\\"").replace('\n', ' ').replace('\r', ' ');}
    private static void check(VariantStore store, VariantSelection selection, Runnable cancellation) throws IOException {
        cancellation.run();store.checkUnchanged();selection.checkUnchanged();
        if (!selection.handle().cache().equals(java.util.UUID.fromString(store.operationHandle().token())) || selection.handle().rows() != store.rows()) throw new IOException("Variant export selection belongs to another source cache.");
    }
}
