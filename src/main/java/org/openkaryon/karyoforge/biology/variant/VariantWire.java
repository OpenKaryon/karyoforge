package org.openkaryon.karyoforge.biology.variant;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Bounded stdin/stdout messages bind every event to an operation, request and owned cache. */
final class VariantWire {
    static final int MAX_BYTES = 9 * 1024 * 1024, MAX_ROWS = 200, MAX_COLUMNS = 256, MAX_PAGE_TEXT = 2 * 1024 * 1024;
    private static final int MAGIC = 0x4b465632;
    enum Operation { IMPORT, DESCRIBE, PAGE, FILTER, FILTER_PAGE, SORT, ORDER_PAGE, FILTER_BEFORE, ORDER_BEFORE, EXPORT_VCF, EXPORT_BGZF, EXPORT_TSV, DETAILS }
    static boolean exporting(Operation op) {return op == Operation.EXPORT_VCF || op == Operation.EXPORT_BGZF || op == Operation.EXPORT_TSV;}
    static boolean filtered(Operation op) {return op == Operation.FILTER_PAGE || op == Operation.FILTER_BEFORE;}
    static boolean ordered(Operation op) {return op == Operation.ORDER_PAGE || op == Operation.ORDER_BEFORE;}
    static boolean paging(Operation op) {return op == Operation.PAGE || filtered(op) || ordered(op);}
    static boolean before(Operation op) {return op == Operation.FILTER_BEFORE || op == Operation.ORDER_BEFORE;}
    record Context(UUID request, Operation operation, UUID cache) {}
    record Request(Context context, Path source, VariantCache.Handle handle, VariantStore.Limits limits, int first, int rows, int[] columns, String expression, long writeBudget, VariantSelection.Handle selection, int sortColumn, boolean ascending, VariantOrder.Handle order, VariantDetails.Query detail) {
        Request(Context context, Path source, VariantCache.Handle handle, VariantStore.Limits limits, int first, int rows, int[] columns, String expression, long writeBudget, VariantSelection.Handle selection, int sortColumn, boolean ascending, VariantOrder.Handle order) {this(context, source, handle, limits, first, rows, columns, expression, writeBudget, selection, sortColumn, ascending, order, null);}
        Request(Context context, Path source, VariantCache.Handle handle, VariantStore.Limits limits, int first, int rows, int[] columns, String expression, long writeBudget, VariantSelection.Handle selection) {this(context, source, handle, limits, first, rows, columns, expression, writeBudget, selection, -1, false, null);}
        Request(Context context, Path source, VariantCache.Handle handle, VariantStore.Limits limits, int first, int rows, int[] columns) {this(context, source, handle, limits, first, rows, columns, null, 0, null);}
        Request {
            source = source.toAbsolutePath().normalize();columns = columns.clone();
            if ((context.operation() == Operation.DETAILS) != (detail != null)) throw new IllegalArgumentException("Variant detail fields differ from their operation.");
            if ((context.operation() == Operation.IMPORT) != (limits != null)) throw new IllegalArgumentException("Variant import limits differ from the requested operation.");
            if (!context.cache().equals(UUID.fromString(handle.token())) || first < 0 || rows < 0 || rows > MAX_ROWS || columns.length > (context.operation() == Operation.EXPORT_TSV ? VariantSchema.MAX_COLUMNS : MAX_COLUMNS)) throw new IllegalArgumentException("Invalid bounded variant operation request.");
            boolean filter = context.operation() == Operation.FILTER, sort = context.operation() == Operation.SORT, export = exporting(context.operation()), tsv = context.operation() == Operation.EXPORT_TSV, selected = filtered(context.operation()) || sort || export, ordered = ordered(context.operation());
            if (filter != (expression != null) || filter && (expression.length() > VariantFilter.MAX_BYTES || !StandardCharsets.UTF_8.newEncoder().canEncode(expression) || bytes(expression) > VariantFilter.MAX_BYTES) || (filter || sort || export ? writeBudget <= 0 : writeBudget != 0) || selected != (selection != null) || selected && !selection.cache().equals(context.cache())) throw new IllegalArgumentException("Variant selection request fields differ from their operation/cache.");
            if ((sort ? sortColumn < 0 || sortColumn >= VariantSchema.MAX_COLUMNS : sortColumn != -1 || ascending) || (ordered || tsv && order != null) != (order != null) || order != null && (!order.selection().cache().equals(context.cache()) || tsv && !order.selection().equals(selection)) || !paging(context.operation()) && (first != 0 || rows != 0 || (tsv ? columns.length == 0 : columns.length != 0))) throw new IllegalArgumentException("Variant order/page fields differ from their operation/cache.");
            var unique = new java.util.HashSet<Integer>();for (int column : columns) if (column < 0 || column >= VariantSchema.MAX_COLUMNS || !unique.add(column)) throw new IllegalArgumentException("Invalid or repeated variant page column.");
        }
        @Override public int[] columns() {return columns.clone();}
    }
    record Exported(VariantSelection.Handle selection, VariantOrder.Handle order, int[] columns, VariantExport.Result result) {
        Exported {columns = columns.clone();java.util.Objects.requireNonNull(selection);java.util.Objects.requireNonNull(result);if (result.rows() != selection.matches() || order != null && !order.selection().equals(selection)) throw new IllegalArgumentException("Variant export result differs from its selection/order.");}
        @Override public int[] columns() {return columns.clone();}
    }
    record Reply(VariantRuntime.Summary summary, VariantRuntime.Page page, VariantSelection.Handle selection, VariantRuntime.FilteredPage filteredPage, VariantOrder.Handle order, VariantRuntime.OrderedPage orderedPage, Exported exported, VariantDetails.Page details) {
        Reply(VariantRuntime.Summary summary, VariantRuntime.Page page, VariantSelection.Handle selection, VariantRuntime.FilteredPage filteredPage, VariantOrder.Handle order, VariantRuntime.OrderedPage orderedPage, Exported exported) {this(summary, page, selection, filteredPage, order, orderedPage, exported, null);}
        Reply(VariantRuntime.Summary summary, VariantRuntime.Page page, VariantSelection.Handle selection, VariantRuntime.FilteredPage filteredPage, VariantOrder.Handle order, VariantRuntime.OrderedPage orderedPage) {this(summary, page, selection, filteredPage, order, orderedPage, null);}
        Reply(VariantRuntime.Summary summary, VariantRuntime.Page page, VariantSelection.Handle selection, VariantRuntime.FilteredPage filteredPage) {this(summary, page, selection, filteredPage, null, null);}
        Reply(VariantRuntime.Summary summary, VariantRuntime.Page page) {this(summary, page, null, null);}
        Reply {if ((summary == null ? 0 : 1) + (page == null ? 0 : 1) + (selection == null ? 0 : 1) + (filteredPage == null ? 0 : 1) + (order == null ? 0 : 1) + (orderedPage == null ? 0 : 1) + (exported == null ? 0 : 1) + (details == null ? 0 : 1) != 1) throw new IllegalArgumentException("A variant reply requires exactly one result.");}
    }
    static final class SyntaxFailure extends IOException {
        private final int position;SyntaxFailure(String message, int position) {super(message);this.position = position;}int position() {return position;}
    }
    private VariantWire() {}
    static void request(OutputStream stream, Request request) throws IOException {
        var output = new DataOutputStream(new LimitedOutput(stream));header(output, request.context());text(output, request.source().toString(), 65_536);text(output, request.handle().directory().toString(), 65_536);text(output, request.handle().token(), 36);
        if (request.context().operation() == Operation.IMPORT) {var limits = request.limits();output.writeLong(limits.cacheBytes());output.writeInt(limits.dictionaryBytes());output.writeInt(limits.dictionaryEntries());output.writeInt(limits.bufferBytes());output.writeInt(limits.channels());}
        if (paging(request.context().operation())) {output.writeInt(request.first());output.writeInt(request.rows());output.writeInt(request.columns().length);for (int column : request.columns()) output.writeInt(column);}
        if (request.context().operation() == Operation.FILTER) {text(output, request.expression(), VariantFilter.MAX_BYTES);output.writeLong(request.writeBudget());}
        if (filtered(request.context().operation()) || request.context().operation() == Operation.SORT) selection(output, request.selection());
        if (request.context().operation() == Operation.SORT) {output.writeInt(request.sortColumn());output.writeBoolean(request.ascending());output.writeLong(request.writeBudget());}
        if (ordered(request.context().operation())) order(output, request.order());
        if (exporting(request.context().operation())) {
            selection(output, request.selection());output.writeLong(request.writeBudget());
            if (request.context().operation() == Operation.EXPORT_TSV) {columns(output, request.columns());output.writeBoolean(request.order() != null);if (request.order() != null) order(output, request.order());}
        }
        if (request.detail() != null) {output.writeInt(request.detail().row());output.writeInt(request.detail().firstColumn());}
        output.flush();
    }
    static Request request(InputStream stream) throws IOException {
        var input = new DataInputStream(new LimitedInput(stream));Context context = header(input);
        try {
            Path source = Path.of(text(input, 65_536)), directory = Path.of(text(input, 65_536));if (!source.isAbsolute() || !directory.isAbsolute()) throw new IOException("Variant operation paths must be absolute.");
            var handle = new VariantCache.Handle(directory, text(input, 36));VariantStore.Limits limits = null;int first = 0, rows = 0;int[] columns = new int[0];String expression = null;long budget = 0;VariantSelection.Handle selection = null;VariantOrder.Handle order = null;int sortColumn = -1;boolean ascending = false;
            if (context.operation() == Operation.IMPORT) limits = new VariantStore.Limits(input.readLong(), input.readInt(), input.readInt(), input.readInt(), input.readInt());
            if (paging(context.operation())) {first = input.readInt();rows = input.readInt();columns = new int[count(input, MAX_COLUMNS)];for (int index = 0; index < columns.length; index++) columns[index] = input.readInt();}
            if (context.operation() == Operation.FILTER) {expression = text(input, VariantFilter.MAX_BYTES);budget = input.readLong();}
            if (filtered(context.operation()) || context.operation() == Operation.SORT) selection = selection(input);
            if (context.operation() == Operation.SORT) {sortColumn = input.readInt();ascending = flag(input);budget = input.readLong();}
            if (ordered(context.operation())) order = order(input);
            if (exporting(context.operation())) {
                selection = selection(input);budget = input.readLong();
                if (context.operation() == Operation.EXPORT_TSV) {columns = new int[count(input, VariantSchema.MAX_COLUMNS)];for (int index = 0; index < columns.length; index++) columns[index] = input.readInt();if (flag(input)) order = order(input);}
            }
            var detail = context.operation() == Operation.DETAILS ? new VariantDetails.Query(input.readInt(), input.readInt()) : null;
            if (input.read() != -1) throw new IOException("Unexpected trailing variant request data.");return new Request(context, source, handle, limits, first, rows, columns, expression, budget, selection, sortColumn, ascending, order, detail);
        } catch (IllegalArgumentException invalid) {throw new IOException("Invalid variant operation request.", invalid);}
    }
    static final class Events {
        private final DataOutputStream output;private int progress;private boolean finished;
        Events(OutputStream stream, Context context) throws IOException {output = new DataOutputStream(new LimitedOutput(stream));header(output, context);}
        void progress(double fraction, long rows) throws IOException {if (finished || ++progress > 10_000 || !Double.isFinite(fraction) || fraction < 0 || fraction > 1 || rows < 0 || rows > Integer.MAX_VALUE) throw new IOException("Invalid variant progress event.");output.writeByte(1);output.writeDouble(fraction);output.writeLong(rows);output.flush();}
        void problem(String message) throws IOException {finish();output.writeByte(0);text(output, prefix(message == null ? "Variant operation failed." : message, 4096).text(), 4096);output.flush();}
        void syntax(String message, int position) throws IOException {finish();output.writeByte(3);text(output, prefix(message, 4096).text(), 4096);output.writeInt(position);output.flush();}
        void reply(Reply reply) throws IOException {
            finish();output.writeByte(2);
            if (reply.summary() != null) {output.writeByte(0);summary(output, reply.summary());}
            else if (reply.page() != null) {output.writeByte(1);page(output, reply.page());}
            else if (reply.selection() != null) {output.writeByte(2);selection(output, reply.selection());}
            else if (reply.filteredPage() != null) {output.writeByte(3);filteredPage(output, reply.filteredPage());}
            else if (reply.order() != null) {output.writeByte(4);order(output, reply.order());}
            else if (reply.orderedPage() != null) {output.writeByte(5);orderedPage(output, reply.orderedPage());}
            else if (reply.details() != null) {output.writeByte(7);details(output, reply.details());}
            else {output.writeByte(6);var result = reply.exported();selection(output, result.selection());output.writeBoolean(result.order() != null);if (result.order() != null) order(output, result.order());columns(output, result.columns());output.writeInt(result.result().rows());output.writeLong(result.result().bytes());text(output, result.result().sha256(), 64);}output.flush();
        }
        private void finish() throws IOException {if (finished) throw new IOException("Variant response already completed.");finished = true;}
    }
    static Reply reply(InputStream stream, Request expected, VariantRuntime.Progress progress) throws IOException {
        var input = new DataInputStream(new LimitedInput(stream));if (!header(input).equals(expected.context())) throw new IOException("Variant response belongs to another request or source cache.");int events = 0;
        while (true) {
            int type = input.readUnsignedByte();
            if (type == 1) {double fraction = input.readDouble();long rows = input.readLong();if (++events > 10_000 || !Double.isFinite(fraction) || fraction < 0 || fraction > 1 || rows < 0 || rows > Integer.MAX_VALUE) throw new IOException("Invalid variant progress event.");progress.update(fraction, rows);continue;}
            if (type == 0) {String message = text(input, 4096);if (input.read() != -1) throw new IOException("Unexpected trailing variant error output.");throw new IOException(message);}
            if (type == 3) {
                String message = text(input, 4096);int position = input.readInt();
                if (expected.context().operation() != Operation.FILTER || position < -1 || position > expected.expression().length() || input.read() != -1) throw new IOException("Invalid or trailing variant syntax diagnostic.");throw new SyntaxFailure(message, position);
            }
            if (type != 2) throw new IOException("Unknown variant response event.");
            int result = input.readUnsignedByte();Reply reply;
            try {
                if (result == 0 && (expected.context().operation() == Operation.IMPORT || expected.context().operation() == Operation.DESCRIBE)) reply = new Reply(summary(input), null);
                else if (result == 1 && expected.context().operation() == Operation.PAGE) reply = new Reply(null, page(input));
                else if (result == 2 && expected.context().operation() == Operation.FILTER) reply = new Reply(null, null, selection(input), null);
                else if (result == 3 && filtered(expected.context().operation())) reply = new Reply(null, null, null, filteredPage(input));
                else if (result == 4 && expected.context().operation() == Operation.SORT) reply = new Reply(null, null, null, null, order(input), null);
                else if (result == 5 && ordered(expected.context().operation())) reply = new Reply(null, null, null, null, null, orderedPage(input));
                else if (result == 7 && expected.context().operation() == Operation.DETAILS) reply = new Reply(null, null, null, null, null, null, null, details(input));
                else if (result == 6 && exporting(expected.context().operation())) {
                    var selected = selection(input);var sorted = flag(input) ? order(input) : null;int[] columns = new int[count(input, VariantSchema.MAX_COLUMNS)];for (int index = 0; index < columns.length; index++) columns[index] = input.readInt();
                    var exported = new VariantExport.Result(input.readInt(), input.readLong(), text(input, 64));reply = new Reply(null, null, null, null, null, null, new Exported(selected, sorted, columns, exported));
                }
                else throw new IOException("Variant response has a different operation result.");
            } catch (IllegalArgumentException invalid) {throw new IOException("Invalid bounded variant response.", invalid);}
            if (reply.page() != null) {var page = reply.page();if (page.first() != expected.first() || page.rows().size() > expected.rows() || !java.util.Arrays.equals(page.columns(), expected.columns())) throw new IOException("Variant page belongs to another requested view.");}
            if (reply.selection() != null) {var selection = reply.selection();if (!selection.cache().equals(expected.context().cache()) || !selection.id().equals(expected.context().request()) || !selection.expression().equals(expected.expression())) throw new IOException("Variant selection belongs to another filter request.");}
            if (reply.filteredPage() != null) {var page = reply.filteredPage();if (!page.selection().equals(expected.selection()) || !range(expected, page.first(), page.next(), page.rows().size()) || !java.util.Arrays.equals(page.columns(), expected.columns())) throw new IOException("Filtered variant page belongs to another requested selection/view.");}
            if (reply.order() != null) {var order = reply.order();if (!order.selection().equals(expected.selection()) || !order.id().equals(expected.context().request()) || order.column() != expected.sortColumn() || order.ascending() != expected.ascending()) throw new IOException("Variant order belongs to another sort request.");}
            if (reply.orderedPage() != null) {var page = reply.orderedPage();if (!page.order().equals(expected.order()) || !range(expected, page.first(), page.next(), page.rows().size()) || !java.util.Arrays.equals(page.columns(), expected.columns())) throw new IOException("Ordered page belongs to another request or view.");}
            if (reply.details() != null && !reply.details().query().equals(expected.detail())) throw new IOException("Variant details belong to another source row or field cursor.");
            if (reply.exported() != null) {var exported = reply.exported();if (!exported.selection().equals(expected.selection()) || !java.util.Objects.equals(exported.order(), expected.order()) || !java.util.Arrays.equals(exported.columns(), expected.columns()) || exported.result().bytes() > expected.writeBudget()) throw new IOException("Variant export reply belongs to another requested selection/order/view or exceeds its budget.");}
            if (input.read() != -1) throw new IOException("Unexpected trailing variant response output.");return reply;
        }
    }
    private static void details(DataOutputStream output, VariantDetails.Page page) throws IOException {
        output.writeInt(page.query().row());output.writeInt(page.query().firstColumn());output.writeInt(page.sourceRows());output.writeInt(page.schemaColumns());output.writeInt(page.nextColumn());nullable(output, page.note(), VariantDetails.MAX_NOTE_BYTES);output.writeBoolean(page.noteClipped());output.writeInt(page.fields().size());
        for (var field : page.fields()) {output.writeInt(field.column());text(output, field.value(), VariantDetails.MAX_VALUE_BYTES);output.writeBoolean(field.clipped());}
    }
    private static VariantDetails.Page details(DataInputStream input) throws IOException {
        var query = new VariantDetails.Query(input.readInt(), input.readInt());int rows = input.readInt(), columns = input.readInt(), next = input.readInt();String note = nullable(input, VariantDetails.MAX_NOTE_BYTES);boolean clipped = flag(input);int size = count(input, VariantDetails.MAX_FIELDS);var fields = new ArrayList<VariantDetails.Field>();
        for (int index = 0; index < size; index++) fields.add(new VariantDetails.Field(input.readInt(), text(input, VariantDetails.MAX_VALUE_BYTES), flag(input)));
        return new VariantDetails.Page(query, rows, columns, next, note, clipped, fields);
    }
    private static boolean range(Request request, int first, int next, int count) {return count <= request.rows() && (before(request.context().operation()) ? next == request.first() && first >= Math.max(0, request.first() - request.rows()) : first == request.first());}
    private static void order(DataOutputStream output, VariantOrder.Handle handle) throws IOException {selection(output, handle.selection());uuid(output, handle.id());output.writeInt(handle.column());output.writeBoolean(handle.ascending());}
    private static VariantOrder.Handle order(DataInputStream input) throws IOException {return new VariantOrder.Handle(selection(input), uuid(input), input.readInt(), flag(input));}
    private static void orderedPage(DataOutputStream output, VariantRuntime.OrderedPage page) throws IOException {order(output, page.order());output.writeInt(page.first());output.writeInt(page.next());columns(output, page.columns());rows(output, page.rows());}
    private static VariantRuntime.OrderedPage orderedPage(DataInputStream input) throws IOException {var handle = order(input);int first = input.readInt(), next = input.readInt();int[] columns = columns(input);return new VariantRuntime.OrderedPage(handle, first, next, columns, rows(input));}
    private static void summary(DataOutputStream output, VariantRuntime.Summary summary) throws IOException {
        output.writeInt(summary.rows());output.writeBoolean(summary.decompressed());output.writeLong(summary.cacheBytes());nullable(output, summary.warning(), 4096);output.writeBoolean(summary.warningClipped());output.writeInt(summary.columns().size());
        for (var column : summary.columns()) {text(output, column.name(), VariantSchema.MAX_NAME_BYTES);output.writeByte(column.kind().ordinal());output.writeLong(column.present());text(output, column.description(), 4096);output.writeBoolean(column.descriptionClipped());output.writeBoolean(column.derived());}
    }
    private static VariantRuntime.Summary summary(DataInputStream input) throws IOException {
        int rows = input.readInt();boolean decompressed = flag(input);long bytes = input.readLong();String warning = nullable(input, 4096);boolean clipped = flag(input);int count = count(input, VariantSchema.MAX_COLUMNS);var columns = new ArrayList<VariantRuntime.Column>();
        for (int index = 0; index < count; index++) {String name = text(input, VariantSchema.MAX_NAME_BYTES);int kind = input.readUnsignedByte();if (kind > 1) throw new IOException("Invalid variant column kind.");long present = input.readLong();String description = text(input, 4096);columns.add(new VariantRuntime.Column(name, VariantSchema.Kind.values()[kind], present, description, flag(input), flag(input)));}
        return new VariantRuntime.Summary(rows, decompressed, bytes, warning, clipped, columns);
    }
    private static void selection(DataOutputStream output, VariantSelection.Handle handle) throws IOException {uuid(output, handle.cache());uuid(output, handle.id());output.writeInt(handle.rows());output.writeInt(handle.matches());text(output, handle.expression(), VariantFilter.MAX_BYTES);}
    private static VariantSelection.Handle selection(DataInputStream input) throws IOException {return new VariantSelection.Handle(uuid(input), uuid(input), input.readInt(), input.readInt(), text(input, VariantFilter.MAX_BYTES));}
    private static void page(DataOutputStream output, VariantRuntime.Page page) throws IOException {
        output.writeInt(page.totalRows());output.writeInt(page.first());output.writeInt(page.next());columns(output, page.columns());rows(output, page.rows());
    }
    private static VariantRuntime.Page page(DataInputStream input) throws IOException {int total = input.readInt(), first = input.readInt(), next = input.readInt();int[] columns = columns(input);return new VariantRuntime.Page(total, first, next, columns, rows(input));}
    private static void filteredPage(DataOutputStream output, VariantRuntime.FilteredPage page) throws IOException {selection(output, page.selection());output.writeInt(page.first());output.writeInt(page.next());columns(output, page.columns());rows(output, page.rows());}
    private static VariantRuntime.FilteredPage filteredPage(DataInputStream input) throws IOException {var handle = selection(input);int first = input.readInt(), next = input.readInt();int[] columns = columns(input);return new VariantRuntime.FilteredPage(handle, first, next, columns, rows(input));}
    private static void columns(DataOutputStream output, int[] columns) throws IOException {output.writeInt(columns.length);for (int column : columns) output.writeInt(column);}
    private static int[] columns(DataInputStream input) throws IOException {int[] columns = new int[count(input, MAX_COLUMNS)];for (int index = 0; index < columns.length; index++) columns[index] = input.readInt();return columns;}
    private static void rows(DataOutputStream output, List<VariantRuntime.Row> rows) throws IOException {
        output.writeInt(rows.size());for (var row : rows) {output.writeInt(row.index());nullable(output, row.note(), 4096);output.writeBoolean(row.noteClipped());output.writeInt(row.cells().size());for (var cell : row.cells()) {nullable(output, cell.text(), 4096);output.writeBoolean(cell.clipped());}}
    }
    private static List<VariantRuntime.Row> rows(DataInputStream input) throws IOException {
        int size = count(input, MAX_ROWS);var rows = new ArrayList<VariantRuntime.Row>();
        for (int index = 0; index < size; index++) {int source = input.readInt();String note = nullable(input, 4096);boolean clipped = flag(input);var cells = new ArrayList<VariantRuntime.Cell>();int count = count(input, MAX_COLUMNS);for (int cell = 0; cell < count; cell++) cells.add(new VariantRuntime.Cell(nullable(input, 4096), flag(input)));rows.add(new VariantRuntime.Row(source, cells, note, clipped));}return List.copyOf(rows);
    }
    record Prefix(String text, boolean clipped) {}
    static Prefix prefix(String value, int maximum) throws IOException {
        if (value == null) return new Prefix(null, false);int bytes = 0, end = 0;
        while (end < value.length()) {int code = value.codePointAt(end);if (Character.isSurrogate(value.charAt(end)) && code == value.charAt(end)) throw new IOException("Invalid Unicode in variant response.");int width = code < 128 ? 1 : code < 2048 ? 2 : code < 65536 ? 3 : 4;if (width > maximum - bytes) break;bytes += width;end += Character.charCount(code);}return new Prefix(value.substring(0, end), end != value.length());
    }
    static int bytes(String value) {return value == null ? 0 : value.getBytes(StandardCharsets.UTF_8).length;}
    private static void header(DataOutputStream output, Context context) throws IOException {output.writeInt(MAGIC);output.writeByte(1);uuid(output, context.request());output.writeByte(context.operation().ordinal());uuid(output, context.cache());}
    private static Context header(DataInputStream input) throws IOException {if (input.readInt() != MAGIC || input.readUnsignedByte() != 1) throw new IOException("Invalid variant protocol header.");UUID request = uuid(input);int operation = input.readUnsignedByte();if (operation >= Operation.values().length) throw new IOException("Unknown variant operation.");return new Context(request, Operation.values()[operation], uuid(input));}
    private static void uuid(DataOutputStream output, UUID value) throws IOException {output.writeLong(value.getMostSignificantBits());output.writeLong(value.getLeastSignificantBits());}
    private static UUID uuid(DataInputStream input) throws IOException {return new UUID(input.readLong(), input.readLong());}
    private static boolean flag(DataInputStream input) throws IOException {int flag = input.readUnsignedByte();if (flag > 1) throw new IOException("Invalid variant protocol flag.");return flag == 1;}
    private static int count(DataInputStream input, int maximum) throws IOException {int count = input.readInt();if (count < 0 || count > maximum) throw new IOException("Variant protocol count exceeds its bound.");return count;}
    private static void text(DataOutputStream output, String value, int maximum) throws IOException {if (value == null || !StandardCharsets.UTF_8.newEncoder().canEncode(value)) throw new IOException("Invalid Unicode in variant message.");byte[] bytes = value.getBytes(StandardCharsets.UTF_8);if (bytes.length > maximum) throw new IOException("Variant message text exceeds its bound.");output.writeInt(bytes.length);output.write(bytes);}
    private static String text(DataInputStream input, int maximum) throws IOException {int length = count(input, maximum);byte[] bytes = input.readNBytes(length);if (bytes.length != length) throw new IOException("Truncated variant protocol text.");return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();}
    private static void nullable(DataOutputStream output, String value, int maximum) throws IOException {output.writeBoolean(value != null);if (value != null) text(output, value, maximum);}
    private static String nullable(DataInputStream input, int maximum) throws IOException {return flag(input) ? text(input, maximum) : null;}
    private static final class LimitedInput extends FilterInputStream {
        private int count;LimitedInput(InputStream input) {super(input);}
        @Override public int read() throws IOException {int value = in.read();if (value >= 0 && ++count > MAX_BYTES) throw new IOException("Variant response exceeds 9 MiB.");return value;}
        @Override public int read(byte[] bytes, int offset, int length) throws IOException {java.util.Objects.checkFromIndexSize(offset,length,bytes.length);if(length==0)return 0;if(count==MAX_BYTES)return read()<0?-1:0;int result=in.read(bytes,offset,Math.min(length,MAX_BYTES-count));if(result>0)count+=result;return result;}
    }
    private static final class LimitedOutput extends FilterOutputStream {
        private int count;LimitedOutput(OutputStream output) {super(output);}
        @Override public void write(int value) throws IOException {if (count == MAX_BYTES) throw new IOException("Variant message exceeds 9 MiB.");out.write(value);count++;}
        @Override public void write(byte[] bytes, int offset, int length) throws IOException {java.util.Objects.checkFromIndexSize(offset,length,bytes.length);if(length>MAX_BYTES-count)throw new IOException("Variant message exceeds 9 MiB.");out.write(bytes,offset,length);count+=length;}
    }
}
