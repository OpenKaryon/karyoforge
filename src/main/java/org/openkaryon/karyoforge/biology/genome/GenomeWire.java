package org.openkaryon.karyoforge.biology.genome;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/** A bounded binary response, independent of the IDE's classpath and JSON runtimes. */
final class GenomeWire {
    static final int MAX_BYTES = 9 * 1024 * 1024;
    private static final int MAGIC = 0x4b464731;
    private GenomeWire() {}

    static void write(OutputStream stream, GenomeResult result) throws IOException {
        var out = new DataOutputStream(new LimitedOutput(stream));
        out.writeInt(MAGIC); out.writeByte(1);
        text(out, result.region().contig(), 1024);
        out.writeInt(result.region().start()); out.writeInt(result.region().end());
        text(out, result.access(), 256);
        out.writeInt(result.items().size());
        for (var item : result.items()) {
            text(out, item.kind(), 32); text(out, item.name(), GenomeResult.MAX_NAME_BYTES);
            out.writeInt(item.start()); out.writeInt(item.end()); out.writeByte(item.reverse() ? 1 : 0);
            text(out, item.detail(), GenomeResult.MAX_DETAIL_BYTES);
        }
        out.writeInt(result.notes().size());
        for (String note : result.notes()) text(out, note, GenomeResult.MAX_DETAIL_BYTES);
        out.writeByte(result.limited() ? 1 : 0); out.writeLong(result.dataBytes()); out.writeLong(result.indexBytes());
        out.flush();
    }
    static void error(OutputStream stream, String message) throws IOException {
        var out = new DataOutputStream(new LimitedOutput(stream));
        out.writeInt(MAGIC); out.writeByte(0);
        text(out, prefix(message == null ? "Indexed query failed." : message, 4096), 4096);
        out.flush();
    }
    static GenomeResult read(InputStream stream) throws IOException {
        var in = new DataInputStream(new LimitedInput(stream));
        if (in.readInt() != MAGIC) throw new IOException("The local genomic decoder returned an invalid protocol header.");
        if (!flag(in)) {
            String message = text(in, 4096);
            if (in.read() != -1) throw new IOException("Unexpected trailing decoder error output.");
            throw new IOException(message);
        }
        try {
            var region = new GenomeRegion(text(in, 1024), in.readInt(), in.readInt());
            String access = text(in, 256);
            int count = count(in, GenomeResult.MAX_ITEMS);
            var items = new ArrayList<GenomeResult.Item>(count);
            for (int index = 0; index < count; index++) {
                items.add(new GenomeResult.Item(text(in, 32), text(in, GenomeResult.MAX_NAME_BYTES), in.readInt(), in.readInt(), flag(in), text(in, GenomeResult.MAX_DETAIL_BYTES)));
            }
            int noteCount = count(in, 64);
            var notes = new ArrayList<String>(noteCount);
            for (int index = 0; index < noteCount; index++) notes.add(text(in, GenomeResult.MAX_DETAIL_BYTES));
            var result = new GenomeResult(region, access, items, notes, flag(in), in.readLong(), in.readLong());
            if (in.read() != -1) throw new IOException("Unexpected trailing local genomic decoder output.");
            return result;
        } catch (IllegalArgumentException invalid) { throw new IOException("The genomic decoder returned an invalid bounded result.", invalid); }
    }
    private static int count(DataInputStream in, int maximum) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > maximum) throw new IOException("Genomic decoder count exceeds its result bound.");
        return count;
    }
    private static boolean flag(DataInputStream in) throws IOException {
        int value = in.readUnsignedByte();
        if (value > 1) throw new IOException("Invalid genomic decoder flag.");
        return value == 1;
    }
    private static void text(DataOutputStream out, String value, int maximum) throws IOException {
        try { GenomeResult.bounded(value, maximum); }
        catch (IllegalArgumentException invalid) { throw new IOException("Genomic decoder text exceeds its UTF-8 bound.", invalid); }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8); out.writeInt(bytes.length); out.write(bytes);
    }
    private static String text(DataInputStream in, int maximum) throws IOException {
        int length = count(in, maximum);
        byte[] bytes = new byte[length]; in.readFully(bytes);
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
    }
    private static String prefix(String value, int maximum) throws IOException {
        int end = Math.min(value.length(), maximum);
        if (end < value.length() && end > 0 && Character.isHighSurrogate(value.charAt(end - 1))) end--;
        byte[] bytes = value.substring(0, end).getBytes(StandardCharsets.UTF_8);
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.IGNORE).decode(ByteBuffer.wrap(bytes, 0, Math.min(bytes.length, maximum))).toString();
    }
    private static final class LimitedInput extends FilterInputStream {
        private int count;
        LimitedInput(InputStream in) { super(in); }
        private void room(int length) throws IOException { if (length > MAX_BYTES - count) throw new IOException("Genomic decoder output exceeds 9 MiB."); }
        @Override public int read() throws IOException { room(1); int value = in.read(); if (value >= 0) count++; return value; }
        @Override public int read(byte[] bytes, int offset, int length) throws IOException {
            room(length); int read = in.read(bytes, offset, length); if (read > 0) count += read; return read;
        }
    }
    private static final class LimitedOutput extends FilterOutputStream {
        private int count;
        LimitedOutput(OutputStream out) { super(out); }
        private void room(int length) throws IOException { if (length > MAX_BYTES - count) throw new IOException("Genomic decoder output exceeds 9 MiB."); }
        @Override public void write(int value) throws IOException { room(1); out.write(value); count++; }
        @Override public void write(byte[] bytes, int offset, int length) throws IOException { room(length); out.write(bytes, offset, length); count += length; }
    }
}
