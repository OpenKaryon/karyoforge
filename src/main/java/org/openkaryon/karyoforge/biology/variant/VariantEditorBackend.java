package org.openkaryon.karyoforge.biology.variant;

import com.intellij.openapi.application.PathManager;
import java.io.IOException;
import java.nio.file.Path;

/** Each editor backend is an owned, independently disposable source snapshot. */
interface VariantEditorBackend extends AutoCloseable {
    record View(int first, int next, int[] columns, java.util.List<VariantRuntime.Row> rows) {
        public View {columns = columns.clone();rows = java.util.List.copyOf(rows);}
        @Override public int[] columns() {return columns.clone();}
        static View of(VariantRuntime.FilteredPage page) {return new View(page.first(), page.next(), page.columns(), page.rows());}
        static View of(VariantRuntime.OrderedPage page) {return new View(page.first(), page.next(), page.columns(), page.rows());}
    }
    @FunctionalInterface interface Opener {VariantEditorBackend open(Path source, VariantRuntime.Progress progress, Runnable cancellation) throws IOException;}
    VariantRuntime.Summary summary();
    VariantSelection.Handle select(String expression, Runnable cancellation) throws IOException, VariantFilter.SyntaxError;
    VariantRuntime.FilteredPage page(VariantSelection.Handle selection, int first, int[] columns, Runnable cancellation) throws IOException;
    default VariantOrder.Handle sort(VariantSelection.Handle selection, int column, boolean ascending, Runnable cancellation) throws IOException {throw new IOException("This source backend does not support sorting.");}
    default VariantRuntime.FilteredPage pageBefore(VariantSelection.Handle selection, int end, int[] columns, Runnable cancellation) throws IOException {throw new IOException("This source backend does not support previous pages.");}
    default VariantRuntime.OrderedPage page(VariantOrder.Handle order, int first, int[] columns, Runnable cancellation) throws IOException {throw new IOException("This source backend does not support ordered pages.");}
    default VariantRuntime.OrderedPage pageBefore(VariantOrder.Handle order, int end, int[] columns, Runnable cancellation) throws IOException {throw new IOException("This source backend does not support previous ordered pages.");}
    default View view(VariantSelection.Handle selection, VariantOrder.Handle order, int first, int[] columns, boolean before, Runnable cancellation) throws IOException {
        return order == null ? View.of(before ? pageBefore(selection, first, columns, cancellation) : page(selection, first, columns, cancellation)) : View.of(before ? pageBefore(order, first, columns, cancellation) : page(order, first, columns, cancellation));
    }
    default VariantExport.Result export(VariantSelection.Handle selection, VariantOrder.Handle order, int[] columns, VariantExport.Format format, Path target, Runnable cancellation, Runnable beforePublish) throws IOException {throw new IOException("This source backend does not support export.");}
    default VariantDetails.Page details(VariantDetails.Query query, Runnable cancellation) throws IOException {throw new IOException("This source backend does not support complete details.");}
    void release(VariantSelection.Handle selection) throws IOException;
    default void release(VariantOrder.Handle order) throws IOException {throw new IOException("This source backend does not own variant orders.");}
    @Override void close();
    static VariantEditorBackend open(Path source, VariantRuntime.Progress progress, Runnable cancellation) throws IOException {
        var session = VariantRuntime.open(source, Path.of(PathManager.getSystemPath(), "karyoforge", "variant-cache"), progress, cancellation);
        return new VariantEditorBackend() {
            @Override public VariantRuntime.Summary summary() {return session.summary();}
            @Override public VariantSelection.Handle select(String expression, Runnable check) throws IOException, VariantFilter.SyntaxError {return session.select(expression, check);}
            @Override public VariantRuntime.FilteredPage page(VariantSelection.Handle selection, int first, int[] columns, Runnable check) throws IOException {return session.page(selection, first, 100, columns, check);}
            @Override public VariantOrder.Handle sort(VariantSelection.Handle selection, int column, boolean ascending, Runnable check) throws IOException {return session.sort(selection, column, ascending, check);}
            @Override public VariantRuntime.FilteredPage pageBefore(VariantSelection.Handle selection, int end, int[] columns, Runnable check) throws IOException {return session.pageBefore(selection, end, 100, columns, check);}
            @Override public VariantRuntime.OrderedPage page(VariantOrder.Handle order, int first, int[] columns, Runnable check) throws IOException {return session.page(order, first, 100, columns, check);}
            @Override public VariantRuntime.OrderedPage pageBefore(VariantOrder.Handle order, int end, int[] columns, Runnable check) throws IOException {return session.pageBefore(order, end, 100, columns, check);}
            @Override public VariantExport.Result export(VariantSelection.Handle selection, VariantOrder.Handle order, int[] columns, VariantExport.Format format, Path target, Runnable check, Runnable beforePublish) throws IOException {return session.export(selection, order, columns, format, target, check, beforePublish);}
            @Override public VariantDetails.Page details(VariantDetails.Query query, Runnable check) throws IOException {return session.details(query, check);}
            @Override public void release(VariantSelection.Handle selection) throws IOException {session.release(selection, () -> {});}
            @Override public void release(VariantOrder.Handle order) throws IOException {session.release(order, () -> {});}
            @Override public void close() {session.close();}
        };
    }
}
