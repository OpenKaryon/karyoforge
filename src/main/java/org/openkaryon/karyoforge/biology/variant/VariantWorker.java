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
            try {reply = request.context().operation() == VariantWire.Operation.PAGE ? new VariantWire.Reply(null, page(store, request, cancellation)) : new VariantWire.Reply(summary(store), null);cancellation.run();store.checkUnchanged();}
            finally {store.detach();}
        } catch (IOException | IllegalArgumentException | IllegalStateException | java.io.UncheckedIOException failure) {events.problem(failure.getMessage());return;}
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
    static VariantRuntime.Page page(VariantStore store, VariantWire.Request request, Runnable cancellation) throws IOException {
        if (request.first() > store.rows()) throw new IOException("Variant page starts beyond its source.");int[] columns = request.columns();for (int column : columns) if (column >= store.schema().columns().size()) throw new IOException("Variant page column is outside its schema.");
        var rows = new ArrayList<VariantRuntime.Row>();int remaining = VariantWire.MAX_PAGE_TEXT;long end = Math.min(store.rows(), (long) request.first() + request.rows());
        for (int index = request.first(); index < end; index++) {
            cancellation.run();var source = store.row(index, cancellation);String[] values = source.values();var cells = new ArrayList<VariantRuntime.Cell>();var note = VariantWire.prefix(source.note(), 4096);int bytes = VariantWire.bytes(note.text());
            for (int column : columns) {var value = VariantWire.prefix(values[column], 4096);bytes += VariantWire.bytes(value.text());cells.add(new VariantRuntime.Cell(value.text(), value.clipped()));}
            if (bytes > remaining) break;remaining -= bytes;rows.add(new VariantRuntime.Row(index, cells, note.text(), note.clipped()));
        }
        return new VariantRuntime.Page(store.rows(), request.first(), request.first() + rows.size(), columns, rows);
    }
}
