package org.openkaryon.karyoforge.biology.variant;

import java.io.IOException;
import java.util.ArrayList;

/** Worker commands receive only explicit local source/cache ownership through the bounded wire. */
public final class VariantWorker {
    private VariantWorker() {}
    public static void main(String[] args) throws IOException {
        if (args.length != 0) throw new IOException("Variant workers require their bounded stdin request.");var request = VariantWire.request(System.in);var events = new VariantWire.Events(System.out, request.context());VariantWire.Reply reply;
        try {
            Runnable cancellation = () -> {if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException("Variant worker interrupted.");};
            long[] last = {0};VariantStore.Progress progress = (fraction, rows) -> {
                long now = System.nanoTime();if (fraction != 1 && now - last[0] < 250_000_000) return;last[0] = now;
                try {events.progress(fraction, rows);}catch (IOException failure) {throw new java.io.UncheckedIOException(failure);}
            };
            VariantStore store = request.context().operation() == VariantWire.Operation.IMPORT ? VariantStore.importInto(request.source(), request.handle(), request.limits(), progress, cancellation) : VariantStore.reopen(request.source(), request.handle(), cancellation);
            try {
                reply = switch (request.context().operation()) {
                    case IMPORT, DESCRIBE -> new VariantWire.Reply(summary(store), null);
                    case DETAILS -> new VariantWire.Reply(null, null, null, null, null, null, null, VariantDetails.read(store, request.detail(), cancellation));
                    case PAGE -> new VariantWire.Reply(null, page(store, request, cancellation));
                    case FILTER -> {
                        var selected = VariantFilter.select(request.expression(), store, request.writeBudget(), request.context().request(), cancellation);
                        try {yield new VariantWire.Reply(null, null, selected.handle(), null);}finally {selected.detach();}
                    }
                    case SORT -> {
                        var order = VariantOrder.sort(store, new VariantOrder.Handle(request.selection(), request.context().request(), request.sortColumn(), request.ascending()), request.writeBudget(), 32_768, cancellation);
                        try {yield new VariantWire.Reply(null, null, null, null, order.handle(), null);}finally {order.detach();}
                    }
                    case EXPORT_VCF, EXPORT_BGZF, EXPORT_TSV -> new VariantWire.Reply(null, null, null, null, null, null, new VariantWire.Exported(request.selection(), request.order(), request.columns(), VariantExportArtifact.write(store, request, cancellation)));
                    case ORDER_PAGE, ORDER_BEFORE -> {
                        var order = VariantOrder.reopen(store, request.order(), cancellation);
                        try {yield new VariantWire.Reply(null, null, null, null, null, orderedPage(store, order, request, cancellation));}finally {order.detach();}
                    }
                    case FILTER_PAGE, FILTER_BEFORE -> {
                        var selected = VariantSelection.reopen(store, request.selection(), cancellation);
                        try {yield new VariantWire.Reply(null, null, null, filteredPage(store, selected, request, cancellation));}finally {selected.detach();}
                    }
                };cancellation.run();store.checkUnchanged();
            }
            finally {store.detach();}
        } catch (VariantFilter.SyntaxError failure) {events.syntax(failure.getMessage(), failure.position());return;}
        catch (IOException | IllegalArgumentException | IllegalStateException | java.io.UncheckedIOException failure) {events.problem(failure.getMessage());return;}
        events.reply(reply);
    }
    static VariantRuntime.Summary summary(VariantStore store) throws IOException {
        var columns = new ArrayList<VariantRuntime.Column>();int remaining = 1024 * 1024;
        for (int index = 0; index < store.schema().columns().size(); index++) {
            var column = store.schema().columns().get(index);var description = VariantWire.prefix(column.description(), Math.min(4096, remaining));remaining -= VariantWire.bytes(description.text());
            columns.add(new VariantRuntime.Column(column.name(), column.kind(), store.present(index), description.text(), description.clipped(), column.derived()));
        }
        var warning = VariantWire.prefix(store.schema().warning(), 4096);return new VariantRuntime.Summary(store.rows(), store.decompressed(), store.writtenBytes(), warning.text(), warning.clipped(), columns);
    }
    private static void columns(VariantStore store, int[] columns) throws IOException {for (int column : columns) if (column >= store.schema().columns().size()) throw new IOException("Variant page column is outside its schema.");}
    private static VariantRuntime.Row row(VariantStore store, int index, int[] columns, Runnable cancellation) throws IOException {
        cancellation.run();var source = store.row(index, cancellation);String[] values = source.values();var cells = new ArrayList<VariantRuntime.Cell>();var note = VariantWire.prefix(source.note(), 4096);
        for (int column : columns) {var value = VariantWire.prefix(values[column], 4096);cells.add(new VariantRuntime.Cell(value.text(), value.clipped()));}
        return new VariantRuntime.Row(index, cells, note.text(), note.clipped());
    }
    private static int bytes(VariantRuntime.Row row) {int bytes = VariantWire.bytes(row.note());for (var cell : row.cells()) bytes += VariantWire.bytes(cell.text());return bytes;}
    static VariantRuntime.Page page(VariantStore store, VariantWire.Request request, Runnable cancellation) throws IOException {
        if (request.first() > store.rows()) throw new IOException("Variant page starts beyond its source.");int[] columns = request.columns();columns(store, columns);var rows = new ArrayList<VariantRuntime.Row>();int remaining = VariantWire.MAX_PAGE_TEXT;long end = Math.min(store.rows(), (long) request.first() + request.rows());
        for (int index = request.first(); index < end; index++) {var row = row(store, index, columns, cancellation);int bytes = bytes(row);if (bytes > remaining) break;remaining -= bytes;rows.add(row);}
        return new VariantRuntime.Page(store.rows(), request.first(), request.first() + rows.size(), columns, rows);
    }
    private static java.util.List<VariantRuntime.Row> selectedRows(VariantStore store, int[] indices, int[] columns, boolean before, Runnable cancellation) throws IOException {
        columns(store, columns);var rows = new ArrayList<VariantRuntime.Row>();int remaining = VariantWire.MAX_PAGE_TEXT;
        for (int at = 0; at < indices.length; at++) {int index = indices[before ? indices.length - 1 - at : at];var row = row(store, index, columns, cancellation);int bytes = bytes(row);if (bytes > remaining) break;remaining -= bytes;rows.add(row);}if (before) java.util.Collections.reverse(rows);return rows;
    }
    private static int first(VariantWire.Request request, int matches) throws IOException {if (request.first() > matches) throw new IOException("Variant page starts beyond its result.");return VariantWire.before(request.context().operation()) ? Math.max(0, request.first() - request.rows()) : request.first();}
    static VariantRuntime.FilteredPage filteredPage(VariantStore store, VariantSelection selection, VariantWire.Request request, Runnable cancellation) throws IOException {
        boolean before = VariantWire.before(request.context().operation());int first = first(request, selection.handle().matches());int[] columns = request.columns();var rows = selectedRows(store, selection.page(first, before ? request.first() - first : request.rows(), cancellation), columns, before, cancellation);
        return new VariantRuntime.FilteredPage(selection.handle(), before ? request.first() - rows.size() : first, before ? request.first() : first + rows.size(), columns, rows);
    }
    static VariantRuntime.OrderedPage orderedPage(VariantStore store, VariantOrder order, VariantWire.Request request, Runnable cancellation) throws IOException {
        boolean before = VariantWire.before(request.context().operation());int first = first(request, order.handle().selection().matches());int[] columns = request.columns();var rows = selectedRows(store, order.page(first, before ? request.first() - first : request.rows(), cancellation), columns, before, cancellation);
        return new VariantRuntime.OrderedPage(order.handle(), before ? request.first() - rows.size() : first, before ? request.first() : first + rows.size(), columns, rows);
    }
}
