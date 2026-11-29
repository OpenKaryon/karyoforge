package org.openkaryon.karyoforge.biology.variant;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;

/** External runs and a bounded merge fan-in keep heap independent of matching-row count and key length. */
final class VariantSort {
    private static final int FAN_IN = 16;
    private VariantSort() {}
    static void build(VariantSortFiles files, VariantSelection selected, int runRows) throws IOException {
        var store = files.store;boolean numeric = store.schema().columns().get(files.handle.column()).kind() == VariantSchema.Kind.NUMBER;
        VariantSortFiles.Run spool;VariantSortFiles.Keys keys;
        try (var writer = files.new RunWriter(files.handle.selection().matches());var keyWriter = files.new KeyWriter()) {
            if (numeric) {
                try (var membership = selected.cursor(files.cancellation)) {store.numbers(files.handle.column(), (row, number) -> {if (membership.next()) writer.add(new VariantSortFiles.Entry(row, number, -1, -1));}, files.cancellation);membership.finish();selected.checkUnchanged();}
            }else if (store.indexed(files.handle.column())) {
                var dictionary = store.dictionary(files.handle.column());long[] offsets = new long[dictionary.size()];Arrays.fill(offsets, -2);int[] lengths = new int[dictionary.size()];
                try (var membership = selected.cursor(files.cancellation)) {
                store.codes(files.handle.column(), (row, code) -> {
                    if (!membership.next()) return;if (code < 0) {writer.add(new VariantSortFiles.Entry(row, Double.NaN, -1, -1));return;}
                    if (offsets[code] == -2) {var key = keyWriter.key(row, dictionary.get(code));offsets[code] = key.offset();lengths[code] = key.length();}writer.add(new VariantSortFiles.Entry(row, Double.NaN, offsets[code], lengths[code]));
                }, files.cancellation);membership.finish();selected.checkUnchanged();}
            }else selected.scan(row -> writer.add(keyWriter.key(row, store.value(row, files.handle.column(), files.cancellation))), files.cancellation);
            spool = writer.finish();keys = keyWriter.finish();
        }
        try (var keyReader = files.new KeyReader(keys)) {
            Comparator<VariantSortFiles.Entry> comparator = (left, right) -> {
                files.cancellation.run();boolean a = numeric ? Double.isNaN(left.number()) : left.length() < 0, b = numeric ? Double.isNaN(right.number()) : right.length() < 0;if (a || b) return a ? b ? Integer.compare(left.row(), right.row()) : 1 : -1;
                int order;try {order = numeric ? Double.compare(left.number(), right.number()) : keyReader.compare(left, right);}catch (IOException error) {throw new UncheckedIOException(error);}if (order != 0) return files.handle.ascending() ? order : -order;return Integer.compare(left.row(), right.row());
            };
            var levels = new ArrayList<ArrayList<VariantSortFiles.Run>>();
            try (var input = files.new RunReader(spool)) {
                int remaining = spool.count();while (remaining > 0) {
                    int size = Math.min(runRows, remaining);var rows = new VariantSortFiles.Entry[size];for (int at = 0; at < size; at++) rows[at] = input.next();Arrays.sort(rows, comparator);
                    VariantSortFiles.Run run;try (var writer = files.new RunWriter(size)) {for (var row : rows) writer.add(row);run = writer.finish();}add(files, levels, 0, run, comparator);remaining -= size;
                }if (input.next() != null) throw new IOException("Variant sort spool contains unexpected rows.");
            }
            files.remove(spool.path());var pending = new ArrayList<VariantSortFiles.Run>();for (var level : levels) pending.addAll(level);
            while (pending.size() > 1) {int count = Math.min(FAN_IN, pending.size());var group = List.copyOf(pending.subList(0, count));var run = merge(files, group, comparator);pending.subList(0, count).clear();pending.add(run);}
            keyReader.verify();writeOrder(files, pending.isEmpty() ? null : pending.getFirst());
        }catch (UncheckedIOException error) {throw error.getCause();}
        files.remove(keys.path());
    }
    private static void add(VariantSortFiles files, ArrayList<ArrayList<VariantSortFiles.Run>> levels, int index, VariantSortFiles.Run run, Comparator<VariantSortFiles.Entry> comparator) throws IOException {
        if (index >= 8) throw new IOException("Variant sort exceeds its bounded merge depth.");while (levels.size() <= index) levels.add(new ArrayList<>());var level = levels.get(index);level.add(run);
        if (level.size() == FAN_IN) {var merged = merge(files, level, comparator);level.clear();add(files, levels, index + 1, merged, comparator);}
    }
    private record Head(int input, VariantSortFiles.Entry entry) {}
    private static VariantSortFiles.Run merge(VariantSortFiles files, List<VariantSortFiles.Run> runs, Comparator<VariantSortFiles.Entry> comparator) throws IOException {
        long count = 0;for (var run : runs) count += run.count();if (count > files.handle.selection().matches() || runs.size() > FAN_IN) throw new IOException("Invalid bounded variant merge.");var readers = new ArrayList<VariantSortFiles.RunReader>();
        VariantSortFiles.Run result;
        try (var writer = files.new RunWriter((int) count)) {
            var queue = new PriorityQueue<Head>((left, right) -> comparator.compare(left.entry(), right.entry()));
            for (var run : runs) {var reader = files.new RunReader(run);readers.add(reader);var entry = reader.next();if (entry != null) queue.add(new Head(readers.size() - 1, entry));}
            while (!queue.isEmpty()) {files.cancellation.run();var head = queue.remove();writer.add(head.entry());var next = readers.get(head.input()).next();if (next != null) queue.add(new Head(head.input(), next));}result = writer.finish();
        }finally {IOException failure = null;for (var reader : readers) try {reader.close();}catch (IOException error) {failure = error;}if (failure != null) throw failure;}
        for (var run : runs) files.remove(run.path());return result;
    }
    private static void writeOrder(VariantSortFiles files, VariantSortFiles.Run run) throws IOException {
        int matches = files.handle.selection().matches();var block = ByteBuffer.allocate(VariantOrder.BLOCK);int ordinal = 0, count = 0;
        try (var output = new BufferedOutputStream(files.create(VariantOrder.path(files.store, files.handle.id(), ".rows")), 8192);var input = run == null ? null : files.new RunReader(run)) {
            if (input != null) while (true) {var entry = input.next();if (entry == null) break;if (count == 0) {block.clear();block.putInt(ordinal / VariantOrder.ROWS).putInt(0);}block.putInt(entry.row());count++;ordinal++;
                if (count == VariantOrder.ROWS || ordinal == matches) {files.cancellation.run();files.budget.add(VariantOrder.BLOCK);block.putInt(4, count);Arrays.fill(block.array(), 8 + count * 4, VariantOrder.BLOCK - 32, (byte) 0);System.arraycopy(files.hash(block.array(), VariantOrder.BLOCK - 32), 0, block.array(), VariantOrder.BLOCK - 32, 32);output.write(block.array());count = 0;}
            }if (ordinal != matches) throw new IOException("Variant ordered result has a different match count.");
        }if (run != null) files.remove(run.path());files.store.checkUnchanged();files.cancellation.run();
    }
}
