package org.openkaryon.karyoforge.biology.variant;

import org.openkaryon.karyoforge.data.process.OwnedJavaProcess;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** IDE-side handles own cache lifetime; complete operations execute in bounded current-Java children. */
public final class VariantRuntime {
    @FunctionalInterface public interface Progress {void update(double fraction, long rows);}
    public record Column(String name, VariantSchema.Kind kind, long present, String description, boolean descriptionClipped, boolean derived) {
        public Column {require(name != null && !name.isBlank() && kind != null && present >= 0, "Invalid variant column.");bounded(name, VariantSchema.MAX_NAME_BYTES);bounded(description, 4096);}
    }
    public record Summary(int rows, boolean decompressed, long cacheBytes, String warning, boolean warningClipped, List<Column> columns) {
        public Summary {
            require(rows >= 0 && cacheBytes >= 0 && columns.size() <= VariantSchema.MAX_COLUMNS, "Invalid variant summary.");columns = List.copyOf(columns);long names = 0, descriptions = 0;var unique = new java.util.HashSet<String>();
            if (warning != null) bounded(warning, 4096);require(warning != null || !warningClipped, "A missing warning cannot be clipped.");
            for (var column : columns) {require(column.present() <= rows && unique.add(column.name().toLowerCase(java.util.Locale.ROOT)), "Invalid or repeated variant column.");names += VariantWire.bytes(column.name());descriptions += VariantWire.bytes(column.description());}
            require(names <= VariantSchema.MAX_NAME_BYTES && descriptions <= 1024 * 1024, "Variant summary text exceeds its combined limits.");
        }
    }
    public record Cell(String text, boolean clipped) {public Cell {if (text != null) bounded(text, 4096);require(text != null || !clipped, "A missing cell cannot be clipped.");}}
    public record Row(int index, List<Cell> cells, String note, boolean noteClipped) {public Row {require(index >= 0 && cells.size() <= VariantWire.MAX_COLUMNS, "Invalid variant row.");cells = List.copyOf(cells);if (note != null) bounded(note, 4096);require(note != null || !noteClipped, "A missing note cannot be clipped.");}}
    public record Page(int totalRows, int first, int next, int[] columns, List<Row> rows) {
        public Page {
            columns = columns.clone();rows = List.copyOf(rows);require(totalRows >= 0 && first >= 0 && next >= first && next <= totalRows && rows.size() == next - first && rows.size() <= VariantWire.MAX_ROWS && columns.length <= VariantWire.MAX_COLUMNS, "Invalid bounded variant page.");
            var unique = new java.util.HashSet<Integer>();for (int column : columns) require(column >= 0 && column < VariantSchema.MAX_COLUMNS && unique.add(column), "Invalid variant page columns.");long bytes = 0;
            for (int index = 0; index < rows.size(); index++) {var row = rows.get(index);require(row.index() == first + index && row.cells().size() == columns.length, "Variant page rows differ from their source positions/columns.");bytes += VariantWire.bytes(row.note());for (var cell : row.cells()) bytes += VariantWire.bytes(cell.text());}require(bytes <= VariantWire.MAX_PAGE_TEXT, "Variant page exceeds its combined text budget.");
        }
        @Override public int[] columns() {return columns.clone();}
    }
    public record FilteredPage(VariantSelection.Handle selection, int first, int next, int[] columns, List<Row> rows) {
        public FilteredPage {
            columns = columns.clone();rows = List.copyOf(rows);require(selection != null && first >= 0 && next >= first && next <= selection.matches() && rows.size() == next - first && rows.size() <= VariantWire.MAX_ROWS && columns.length <= VariantWire.MAX_COLUMNS, "Invalid bounded filtered variant page.");
            var unique = new java.util.HashSet<Integer>();for (int column : columns) require(column >= 0 && column < VariantSchema.MAX_COLUMNS && unique.add(column), "Invalid filtered variant page columns.");long bytes = 0;int previous = -1;
            for (var row : rows) {require(row.index() > previous && row.index() < selection.rows() && row.cells().size() == columns.length, "Filtered page rows differ from their source order or columns.");previous = row.index();bytes += VariantWire.bytes(row.note());for (var cell : row.cells()) bytes += VariantWire.bytes(cell.text());}require(bytes <= VariantWire.MAX_PAGE_TEXT, "Filtered page exceeds its combined text budget.");
        }
        @Override public int[] columns() {return columns.clone();}
    }
    public record OrderedPage(VariantOrder.Handle order, int first, int next, int[] columns, List<Row> rows) {
        public OrderedPage {
            columns = columns.clone();rows = List.copyOf(rows);require(order != null && first >= 0 && next >= first && next <= order.selection().matches() && rows.size() == next - first && rows.size() <= VariantWire.MAX_ROWS && columns.length <= VariantWire.MAX_COLUMNS, "Invalid bounded ordered variant page.");
            var unique = new java.util.HashSet<Integer>();for (int column : columns) require(column >= 0 && column < VariantSchema.MAX_COLUMNS && unique.add(column), "Invalid ordered variant page columns.");long bytes = 0;var sourceRows = new java.util.HashSet<Integer>();
            for (var row : rows) {require(row.index() < order.selection().rows() && sourceRows.add(row.index()) && row.cells().size() == columns.length, "Ordered page rows differ from their source or columns.");bytes += VariantWire.bytes(row.note());for (var cell : row.cells()) bytes += VariantWire.bytes(cell.text());}require(bytes <= VariantWire.MAX_PAGE_TEXT, "Ordered page exceeds its combined text budget.");
        }
        @Override public int[] columns() {return columns.clone();}
    }
    private VariantRuntime() {}
    private static void require(boolean condition, String message) {if (!condition) throw new IllegalArgumentException(message);}
    private static void bounded(String value, int maximum) {require(value != null && StandardCharsets.UTF_8.newEncoder().canEncode(value) && VariantWire.bytes(value) <= maximum, "Variant result text exceeds its UTF-8 bound.");}
    public static Session open(Path source, Path root, Progress progress, Runnable cancellation) throws IOException {cancellation.run();return open(source, root, VariantStore.Limits.available(root), Duration.ofMinutes(10), progress, cancellation);}
    public static Session open(Path source, Path root, VariantStore.Limits limits, Duration timeout, Progress progress, Runnable cancellation) throws IOException {
        cancellation.run();source = source.toAbsolutePath().normalize();var before = VariantSource.Stamp.read(source);VariantCache.sweep(root, Duration.ofDays(1), cancellation);var handle = VariantCache.create(root);boolean success = false;
        try {var request = request(VariantWire.Operation.IMPORT, source, handle, limits, 0, 0, new int[0]);var reply = exchange(request, timeout, progress, cancellation);before.check(source);var session = new Session(source, handle, reply.summary(), before);success = true;return session;}
        finally {if (!success) purge(handle);}
    }
    private static VariantWire.Request request(VariantWire.Operation operation, Path source, VariantCache.Handle handle, VariantStore.Limits limits, int first, int rows, int[] columns) {return new VariantWire.Request(new VariantWire.Context(UUID.randomUUID(), operation, UUID.fromString(handle.token())), source, handle, limits, first, rows, columns);}
    static VariantWire.Reply exchange(VariantWire.Request request, Duration timeout, Progress progress, Runnable cancellation) throws IOException {
        return OwnedJavaProcess.execute(VariantWorker.class, List.of(), List.of(VariantStore.class, org.openkaryon.karyoforge.data.preview.IndexedBgzfInput.class, htsjdk.samtools.util.zip.DeflaterFactory.class), OwnedJavaProcess.Profile.VARIANT, timeout, output -> VariantWire.request(output, request), input -> VariantWire.reply(input, request, progress), cancellation);
    }

    private static void purge(VariantCache.Handle handle) throws IOException {if (Files.notExists(handle.directory())) return;try (var lease = VariantCache.acquire(handle)) {lease.delete();}}
    public static final class Session implements AutoCloseable {
        private final Path source;private final VariantCache.Handle handle;private final Summary summary;private final VariantSource.Stamp original;
        private final Semaphore operation = new Semaphore(1, true);private final CompletableFuture<Void> disposed = new CompletableFuture<>();private volatile boolean closed;private final java.util.Map<UUID, VariantSelection.Handle> selections = new java.util.HashMap<>();private final java.util.Map<UUID, VariantOrder.Handle> orders = new java.util.HashMap<>();
        private Session(Path source, VariantCache.Handle handle, Summary summary, VariantSource.Stamp original) {this.source = source;this.handle = handle;this.summary = summary;this.original = original;}
        public Summary summary() {return summary;}
        public CompletionStage<Void> disposal() {return disposed.minimalCompletionStage();}
        public Page page(int first, int rows, int[] columns, Runnable cancellation) throws IOException {return page(first, rows, columns, Duration.ofSeconds(30), cancellation);}
        public Page page(int first, int rows, int[] columns, Duration timeout, Runnable cancellation) throws IOException {
            var request = request(VariantWire.Operation.PAGE, source, handle, null, first, rows, columns);var page = operate(request, timeout, cancellation).page();if (page.totalRows() != summary.rows()) throw new IOException("Variant page has a different source row count.");return page;
        }
        public VariantDetails.Page details(VariantDetails.Query query, Runnable cancellation) throws IOException {return details(query, Duration.ofSeconds(30), cancellation);}
        public VariantDetails.Page details(VariantDetails.Query query, Duration timeout, Runnable cancellation) throws IOException {
            checkOpen(cancellation);if (query.row() >= summary.rows() || query.firstColumn() > summary.columns().size()) throw new IllegalArgumentException("Choose a detail row and field cursor within this source.");
            var context = new VariantWire.Context(UUID.randomUUID(), VariantWire.Operation.DETAILS, UUID.fromString(handle.token()));
            var page = operate(new VariantWire.Request(context, source, handle, null, 0, 0, new int[0], null, 0, null, -1, false, null, query), timeout, cancellation).details();
            if (page.sourceRows() != summary.rows() || page.schemaColumns() != summary.columns().size()) throw new IOException("Variant details have a different source or schema size.");return page;
        }
        public Summary refresh(Runnable cancellation) throws IOException {return operate(request(VariantWire.Operation.DESCRIBE, source, handle, null, 0, 0, new int[0]), Duration.ofSeconds(30), cancellation).summary();}
        public VariantSelection.Handle select(String expression, Runnable cancellation) throws IOException, VariantFilter.SyntaxError {
            checkOpen(cancellation);long budget = Files.getFileStore(handle.directory()).getUsableSpace() - 256L * 1024 * 1024;if (budget < 1) throw new IOException("Variant filtering requires 256 MiB of reserved free space.");return select(expression, budget, Duration.ofMinutes(2), cancellation);
        }
        public VariantSelection.Handle select(String expression, long writeBudget, Duration timeout, Runnable cancellation) throws IOException, VariantFilter.SyntaxError {
            if (expression == null) expression = "";var context = new VariantWire.Context(UUID.randomUUID(), VariantWire.Operation.FILTER, UUID.fromString(handle.token()));var request = new VariantWire.Request(context, source, handle, null, 0, 0, new int[0], expression, writeBudget, null);
            try {return operate(request, timeout, cancellation).selection();}catch (VariantWire.SyntaxFailure failure) {throw new VariantFilter.SyntaxError(failure.getMessage(), failure.position());}
        }
        public FilteredPage page(VariantSelection.Handle selection, int first, int rows, int[] columns, Runnable cancellation) throws IOException {return page(selection, first, rows, columns, Duration.ofSeconds(30), cancellation);}
        public FilteredPage page(VariantSelection.Handle selection, int first, int rows, int[] columns, Duration timeout, Runnable cancellation) throws IOException {
            if (selection == null || !selection.cache().equals(UUID.fromString(handle.token()))) throw new IOException("Variant selection is foreign or no longer owned by this session.");var context = new VariantWire.Context(UUID.randomUUID(), VariantWire.Operation.FILTER_PAGE, UUID.fromString(handle.token()));return operate(new VariantWire.Request(context, source, handle, null, first, rows, columns, null, 0, selection), timeout, cancellation).filteredPage();
        }
        public FilteredPage pageBefore(VariantSelection.Handle selection, int end, int rows, int[] columns, Runnable cancellation) throws IOException {
            if (selection == null || !selection.cache().equals(UUID.fromString(handle.token()))) throw new IOException("Variant selection is foreign or no longer owned by this session.");
            var context = new VariantWire.Context(UUID.randomUUID(), VariantWire.Operation.FILTER_BEFORE, UUID.fromString(handle.token()));return operate(new VariantWire.Request(context, source, handle, null, end, rows, columns, null, 0, selection), Duration.ofSeconds(30), cancellation).filteredPage();
        }
        public VariantOrder.Handle sort(VariantSelection.Handle selection, int column, boolean ascending, Runnable cancellation) throws IOException {
            checkOpen(cancellation);long budget = Files.getFileStore(handle.directory()).getUsableSpace() - 256L * 1024 * 1024;if (budget < 1) throw new IOException("Variant sorting requires 256 MiB of reserved free space.");return sort(selection, column, ascending, budget, Duration.ofMinutes(15), cancellation);
        }
        public VariantOrder.Handle sort(VariantSelection.Handle selection, int column, boolean ascending, long writeBudget, Duration timeout, Runnable cancellation) throws IOException {
            if (selection == null || !selection.cache().equals(UUID.fromString(handle.token()))) throw new IOException("Variant selection is foreign or no longer owned by this session.");
            if (column < 0 || column >= summary.columns().size()) throw new IllegalArgumentException("Choose a sort column from this source.");var context = new VariantWire.Context(UUID.randomUUID(), VariantWire.Operation.SORT, UUID.fromString(handle.token()));return operate(new VariantWire.Request(context, source, handle, null, 0, 0, new int[0], null, writeBudget, selection, column, ascending, null), timeout, cancellation).order();
        }
        public OrderedPage page(VariantOrder.Handle order, int first, int rows, int[] columns, Runnable cancellation) throws IOException {return orderedPage(order, first, rows, columns, false, cancellation);}
        public OrderedPage pageBefore(VariantOrder.Handle order, int end, int rows, int[] columns, Runnable cancellation) throws IOException {return orderedPage(order, end, rows, columns, true, cancellation);}
        private OrderedPage orderedPage(VariantOrder.Handle order, int first, int rows, int[] columns, boolean before, Runnable cancellation) throws IOException {
            if (order == null || !order.selection().cache().equals(UUID.fromString(handle.token()))) throw new IOException("Variant order is foreign or no longer owned by this session.");
            var context = new VariantWire.Context(UUID.randomUUID(), before ? VariantWire.Operation.ORDER_BEFORE : VariantWire.Operation.ORDER_PAGE, UUID.fromString(handle.token()));return operate(new VariantWire.Request(context, source, handle, null, first, rows, columns, null, 0, null, -1, false, order), Duration.ofSeconds(30), cancellation).orderedPage();
        }
        public VariantExport.Result export(VariantSelection.Handle selection, VariantOrder.Handle order, int[] columns, VariantExport.Format format, Path target, Runnable cancellation, Runnable beforePublish) throws IOException {
            return export(selection, order, columns, format, target, Long.MAX_VALUE, Duration.ofMinutes(15), cancellation, beforePublish);
        }
        public VariantExport.Result export(VariantSelection.Handle selection, VariantOrder.Handle order, int[] columns, VariantExport.Format format, Path target, long byteBudget, Duration timeout, Runnable cancellation, Runnable beforePublish) throws IOException {
            if (byteBudget < 1 || timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofMinutes(15)) > 0) throw new IllegalArgumentException("Invalid variant export budget or deadline.");
            java.util.Objects.requireNonNull(format);java.util.Objects.requireNonNull(beforePublish);
            long deadline = System.nanoTime() + timeout.toNanos();boolean acquired = false, prepared = false;Throwable error = null;
            Runnable check = () -> {checkOpen(cancellation);if (System.nanoTime() >= deadline) throw new java.io.UncheckedIOException(new IOException("Variant export reached its deadline."));};
            UUID identity = UUID.randomUUID();
            try {
                check.run();while (!(acquired = operation.tryAcquire(50, TimeUnit.MILLISECONDS))) check.run();check.run();original.check(source);known(selection);if (order != null) known(order);
                validateExportTarget(target);long budget = Math.min(byteBudget, exportSpace(target));
                var operation = switch (format) {case VCF -> VariantWire.Operation.EXPORT_VCF;case BGZF -> VariantWire.Operation.EXPORT_BGZF;case TSV -> VariantWire.Operation.EXPORT_TSV;};
                var request = new VariantWire.Request(new VariantWire.Context(identity, operation, UUID.fromString(handle.token())), source, handle, null, 0, 0, columns, null, budget, selection, -1, false, order);
                for (int column : columns) if (column >= summary.columns().size()) throw new IllegalArgumentException("Choose export columns from this source.");
                VariantExportArtifact.prepare(handle, identity);prepared = true;
                try (var file = new VariantExportFile(target, budget, check)) {
                    check.run();var exported = exchange(request, Duration.ofNanos(Math.max(1, deadline - System.nanoTime())), (fraction, rows) -> {}, check).exported();check.run();original.check(source);
                    return VariantExportArtifact.publish(handle, identity, exported.result(), file, () -> {check.run();original.check(source);known(selection);if (order != null) known(order);validateExportTarget(target);beforePublish.run();check.run();original.check(source);}, check);
                }
            } catch (InterruptedException interrupted) {Thread.currentThread().interrupt();var failure = new IOException("Variant export was interrupted.", interrupted);error = failure;throw failure;}
            catch (java.io.UncheckedIOException failure) {error = failure.getCause();throw failure.getCause();}
            catch (IOException | RuntimeException | Error failure) {error = failure;throw failure;}
            finally {
                try {if (prepared) try {VariantExportArtifact.reclaim(handle, identity);}catch (IOException cleanup) {if (error != null) error.addSuppressed(cleanup);else throw cleanup;}}
                finally {if (acquired) operation.release();}
            }
        }
        private void validateExportTarget(Path target) throws IOException {
            target = target.toAbsolutePath().normalize();if (target.getParent() == null) throw new IOException("Select a variant export filename.");Path resolved = target.getParent().toRealPath().resolve(target.getFileName());
            if (resolved.startsWith(handle.directory().toRealPath()) || resolved.equals(source.toRealPath()) || Files.exists(resolved) && Files.isSameFile(resolved, source)) throw new IOException("Export variants outside the original source and its owned cache.");
        }
        private long exportSpace(Path target) throws IOException {
            var cache = Files.getFileStore(handle.directory());var output = Files.getFileStore(target.toAbsolutePath().getParent().toRealPath());long reserve = 256L * 1024 * 1024;
            long available = Math.min(cache.getUsableSpace() - reserve, output.getUsableSpace() - reserve);if (cache.equals(output)) available /= 2;
            if (available < 1) throw new IOException("Variant export requires space for the worker artifact and target staging plus 256 MiB of reserved free space.");return available;
        }
        public void release(VariantOrder.Handle order, Runnable cancellation) throws IOException {
            boolean acquired = false;long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            try {
                checkOpen(cancellation);while (!(acquired = operation.tryAcquire(50, TimeUnit.MILLISECONDS))) {checkOpen(cancellation);if (System.nanoTime() >= deadline) throw new IOException("Variant order release reached its queued deadline.");}
                checkOpen(cancellation);if (System.nanoTime() >= deadline) throw new IOException("Variant order release reached its queued deadline.");known(order);VariantOrder.reclaimRequest(handle, order.id(), false);orders.remove(order.id());checkOpen(cancellation);
            }catch (InterruptedException interrupted) {Thread.currentThread().interrupt();throw new IOException("Variant order release was interrupted.", interrupted);}finally {if (acquired) operation.release();}
        }
        public void release(VariantSelection.Handle selection, Runnable cancellation) throws IOException {
            boolean acquired = false;long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            try {
                checkOpen(cancellation);while (!(acquired = operation.tryAcquire(50, TimeUnit.MILLISECONDS))) {checkOpen(cancellation);if (System.nanoTime() >= deadline) throw new IOException("Variant selection release reached its queued deadline.");}
                checkOpen(cancellation);if (System.nanoTime() >= deadline) throw new IOException("Variant selection release reached its queued deadline.");known(selection);if (orders.values().stream().anyMatch(order -> order.selection().equals(selection))) throw new IOException("Release dependent variant orders before their selection.");VariantSelection.reclaimRequest(handle, selection.id(), false);selections.remove(selection.id());checkOpen(cancellation);
            }catch (InterruptedException interrupted) {Thread.currentThread().interrupt();throw new IOException("Variant selection release was interrupted.", interrupted);}finally {if (acquired) operation.release();}
        }
        private void known(VariantSelection.Handle selection) throws IOException {if (selection == null || !selection.equals(selections.get(selection.id()))) throw new IOException("Variant selection is foreign, released or no longer owned by this session.");}
        private void known(VariantOrder.Handle order) throws IOException {if (order == null || !order.equals(orders.get(order.id()))) throw new IOException("Variant order is foreign, released or no longer owned by this session.");known(order.selection());}
        private void checkOpen(Runnable cancellation) {if (closed) throw new java.util.concurrent.CancellationException("Variant session closed.");cancellation.run();}
        private VariantWire.Reply operate(VariantWire.Request request, Duration timeout, Runnable cancellation) throws IOException {
            if (timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofMinutes(15)) > 0) throw new IllegalArgumentException("Invalid variant operation deadline.");long deadline = System.nanoTime() + timeout.toNanos();boolean acquired = false, prepared = false, adopted = false;Throwable error = null;
            Runnable check = () -> checkOpen(cancellation);
            try {
                check.run();while (!(acquired = operation.tryAcquire(50, TimeUnit.MILLISECONDS))) {check.run();if (System.nanoTime() >= deadline) throw new IOException("Variant operation reached its queued deadline.");}
                check.run();original.check(source);
                if (VariantWire.filtered(request.context().operation()) || request.context().operation() == VariantWire.Operation.SORT) known(request.selection());
                if (VariantWire.ordered(request.context().operation())) known(request.order());
                if (request.context().operation() == VariantWire.Operation.SORT) {if (orders.size() >= 64) throw new IOException("Release an unused variant order before sorting; at most 64 are retained.");VariantOrder.prepareRequest(handle, request.context().request());prepared = true;}
                if (request.context().operation() == VariantWire.Operation.FILTER) {
                    if (selections.size() >= 64) throw new IOException("Release an unused variant selection before filtering; at most 64 are retained.");VariantSelection.prepareRequest(handle, request.context().request());prepared = true;
                }
                long remaining = deadline - System.nanoTime();if (remaining <= 0) throw new IOException("Variant operation reached its queued deadline.");
                var reply = exchange(request, Duration.ofNanos(remaining), (fraction, rows) -> {}, check);check.run();original.check(source);
                if (reply.selection() != null) {
                    if (reply.selection().rows() != summary.rows()) throw new IOException("Variant selection has a different source row count.");VariantSelection.reclaimRequest(handle, request.context().request(), true);check.run();original.check(source);selections.put(reply.selection().id(), reply.selection());adopted = true;
                }
                if (reply.order() != null) {known(reply.order().selection());VariantOrder.reclaimRequest(handle, request.context().request(), true);check.run();original.check(source);orders.put(reply.order().id(), reply.order());adopted = true;}
                return reply;
            } catch (InterruptedException interrupted) {Thread.currentThread().interrupt();var failure = new IOException("Variant operation was interrupted.", interrupted);error = failure;throw failure;}
            catch (IOException | RuntimeException | Error failure) {error = failure;throw failure;}
            finally {
                try {if (prepared && !adopted) try {if (request.context().operation() == VariantWire.Operation.SORT) VariantOrder.reclaimRequest(handle, request.context().request(), false);else VariantSelection.reclaimRequest(handle, request.context().request(), false);}catch (IOException cleanup) {if (error != null) error.addSuppressed(cleanup);else throw cleanup;}}
                finally {if (acquired) operation.release();}
            }
        }
        @Override public synchronized void close() {
            if (closed) return;closed = true;Thread.ofVirtual().name("karyoforge-variant-disposal").start(() -> {
                boolean acquired = false;try {operation.acquire();acquired = true;purge(handle);disposed.complete(null);}catch (Throwable failure) {disposed.completeExceptionally(failure);}finally {if (acquired) {orders.clear();selections.clear();operation.release();}}
            });
        }
    }
}
