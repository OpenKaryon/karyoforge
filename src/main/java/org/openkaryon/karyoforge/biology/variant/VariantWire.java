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
    enum Operation { IMPORT, DESCRIBE, PAGE }
    record Context(UUID request, Operation operation, UUID cache) {}
    record Request(Context context, Path source, VariantCache.Handle handle, VariantStore.Limits limits, int first, int rows, int[] columns) {
        Request {
            source = source.toAbsolutePath().normalize();columns = columns.clone();
            if ((context.operation() == Operation.IMPORT) != (limits != null)) throw new IllegalArgumentException("Variant import limits differ from the requested operation.");
            if (!context.cache().equals(UUID.fromString(handle.token())) || first < 0 || rows < 0 || rows > MAX_ROWS || columns.length > MAX_COLUMNS) throw new IllegalArgumentException("Invalid bounded variant operation request.");
            var unique = new java.util.HashSet<Integer>();for (int column : columns) if (column < 0 || column >= VariantSchema.MAX_COLUMNS || !unique.add(column)) throw new IllegalArgumentException("Invalid or repeated variant page column.");
        }
        @Override public int[] columns() {return columns.clone();}
    }
    record Reply(VariantRuntime.Summary summary, VariantRuntime.Page page) {}
    private VariantWire() {}
    static void request(OutputStream stream, Request request) throws IOException {
        var output = new DataOutputStream(new LimitedOutput(stream));header(output, request.context());text(output, request.source().toString(), 65_536);text(output, request.handle().directory().toString(), 65_536);text(output, request.handle().token(), 36);
        if (request.context().operation() == Operation.IMPORT) {var limits = request.limits();output.writeLong(limits.cacheBytes());output.writeInt(limits.dictionaryBytes());output.writeInt(limits.dictionaryEntries());output.writeInt(limits.bufferBytes());output.writeInt(limits.channels());}
        if (request.context().operation() == Operation.PAGE) {output.writeInt(request.first());output.writeInt(request.rows());output.writeInt(request.columns().length);for (int column : request.columns()) output.writeInt(column);}
        output.flush();
    }
    static Request request(InputStream stream) throws IOException {
        var input = new DataInputStream(new LimitedInput(stream));Context context = header(input);
        try {
            Path source = Path.of(text(input, 65_536)), directory = Path.of(text(input, 65_536));if (!source.isAbsolute() || !directory.isAbsolute()) throw new IOException("Variant operation paths must be absolute.");
            var handle = new VariantCache.Handle(directory, text(input, 36));VariantStore.Limits limits = null;int first = 0, rows = 0;int[] columns = new int[0];
            if (context.operation() == Operation.IMPORT) limits = new VariantStore.Limits(input.readLong(), input.readInt(), input.readInt(), input.readInt(), input.readInt());
            if (context.operation() == Operation.PAGE) {first = input.readInt();rows = input.readInt();columns = new int[count(input, MAX_COLUMNS)];for (int index = 0; index < columns.length; index++) columns[index] = input.readInt();}
            if (input.read() != -1) throw new IOException("Unexpected trailing variant request data.");return new Request(context, source, handle, limits, first, rows, columns);
        } catch (IllegalArgumentException invalid) {throw new IOException("Invalid variant operation request.", invalid);}
    }
    static final class Events {
        private final DataOutputStream output;private int progress;private boolean finished;
        Events(OutputStream stream, Context context) throws IOException {output = new DataOutputStream(new LimitedOutput(stream));header(output, context);}
        void progress(double fraction, long rows) throws IOException {if (finished || ++progress > 10_000 || !Double.isFinite(fraction) || fraction < 0 || fraction > 1 || rows < 0 || rows > Integer.MAX_VALUE) throw new IOException("Invalid variant progress event.");output.writeByte(1);output.writeDouble(fraction);output.writeLong(rows);output.flush();}
        void problem(String message) throws IOException {finish();output.writeByte(0);text(output, prefix(message == null ? "Variant operation failed." : message, 4096).text(), 4096);output.flush();}
        void reply(Reply reply) throws IOException {
            finish();output.writeByte(2);
            if (reply.summary() != null) {output.writeByte(0);summary(output, reply.summary());}else {output.writeByte(1);page(output, reply.page());}output.flush();
        }
        private void finish() throws IOException {if (finished) throw new IOException("Variant response already completed.");finished = true;}
    }
    static Reply reply(InputStream stream, Request expected, VariantRuntime.Progress progress) throws IOException {
        var input = new DataInputStream(new LimitedInput(stream));if (!header(input).equals(expected.context())) throw new IOException("Variant response belongs to another request or source cache.");int events = 0;
        while (true) {
            int type = input.readUnsignedByte();
            if (type == 1) {double fraction = input.readDouble();long rows = input.readLong();if (++events > 10_000 || !Double.isFinite(fraction) || fraction < 0 || fraction > 1 || rows < 0 || rows > Integer.MAX_VALUE) throw new IOException("Invalid variant progress event.");progress.update(fraction, rows);continue;}
            if (type == 0) {String message = text(input, 4096);if (input.read() != -1) throw new IOException("Unexpected trailing variant error output.");throw new IOException(message);}
            if (type != 2) throw new IOException("Unknown variant response event.");
            int result = input.readUnsignedByte();Reply reply;
            try {
                if (result == 0 && expected.context().operation() != Operation.PAGE) reply = new Reply(summary(input), null);
                else if (result == 1 && expected.context().operation() == Operation.PAGE) reply = new Reply(null, page(input));
                else throw new IOException("Variant response has a different operation result.");
            } catch (IllegalArgumentException invalid) {throw new IOException("Invalid bounded variant response.", invalid);}
            if (input.read() != -1) throw new IOException("Unexpected trailing variant response output.");return reply;
        }
    }
    private static void summary(DataOutputStream output, VariantRuntime.Summary summary) throws IOException {
        output.writeInt(summary.rows());output.writeBoolean(summary.decompressed());output.writeLong(summary.cacheBytes());nullable(output, summary.warning(), 4096);output.writeBoolean(summary.warningClipped());output.writeInt(summary.columns().size());
        for (var column : summary.columns()) {text(output, column.name(), VariantSchema.MAX_NAME_BYTES);output.writeByte(column.kind().ordinal());output.writeLong(column.present());text(output, column.description(), 4096);output.writeBoolean(column.descriptionClipped());output.writeBoolean(column.derived());}
    }
    private static VariantRuntime.Summary summary(DataInputStream input) throws IOException {
        int rows = input.readInt();boolean decompressed = flag(input);long bytes = input.readLong();String warning = nullable(input, 4096);boolean clipped = flag(input);int count = count(input, VariantSchema.MAX_COLUMNS);var columns = new ArrayList<VariantRuntime.Column>();
        for (int index = 0; index < count; index++) {String name = text(input, VariantSchema.MAX_NAME_BYTES);int kind = input.readUnsignedByte();if (kind > 1) throw new IOException("Invalid variant column kind.");long present = input.readLong();String description = text(input, 4096);columns.add(new VariantRuntime.Column(name, VariantSchema.Kind.values()[kind], present, description, flag(input), flag(input)));}
        return new VariantRuntime.Summary(rows, decompressed, bytes, warning, clipped, columns);
    }
    private static void page(DataOutputStream output, VariantRuntime.Page page) throws IOException {
        output.writeInt(page.totalRows());output.writeInt(page.first());output.writeInt(page.next());output.writeInt(page.columns().length);for (int column : page.columns()) output.writeInt(column);output.writeInt(page.rows().size());
        for (var row : page.rows()) {output.writeInt(row.index());nullable(output, row.note(), 4096);output.writeBoolean(row.noteClipped());output.writeInt(row.cells().size());for (var cell : row.cells()) {nullable(output, cell.text(), 4096);output.writeBoolean(cell.clipped());}}
    }
    private static VariantRuntime.Page page(DataInputStream input) throws IOException {
        int total = input.readInt(), first = input.readInt(), next = input.readInt();int[] columns = new int[count(input, MAX_COLUMNS)];for (int index = 0; index < columns.length; index++) columns[index] = input.readInt();int size = count(input, MAX_ROWS);var rows = new ArrayList<VariantRuntime.Row>();
        for (int index = 0; index < size; index++) {int source = input.readInt();String note = nullable(input, 4096);boolean clipped = flag(input);var cells = new ArrayList<VariantRuntime.Cell>();int count = count(input, MAX_COLUMNS);for (int cell = 0; cell < count; cell++) cells.add(new VariantRuntime.Cell(nullable(input, 4096), flag(input)));rows.add(new VariantRuntime.Row(source, cells, note, clipped));}
        return new VariantRuntime.Page(total, first, next, columns, rows);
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
