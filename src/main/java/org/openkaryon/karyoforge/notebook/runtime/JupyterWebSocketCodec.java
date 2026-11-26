package org.openkaryon.karyoforge.notebook.runtime;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** Mandatory Jupyter default WebSocket protocol; no browser JavaScript is used. */
public final class JupyterWebSocketCodec {
    public static final int MAX_FRAME_BYTES = 16 * 1024 * 1024;
    private JupyterWebSocketCodec() {}
    public static JsonObject decode(byte[] frame) {
        if (frame.length < 8 || frame.length > MAX_FRAME_BYTES) throw new IllegalArgumentException("Invalid Jupyter binary message size.");
        ByteBuffer bytes = ByteBuffer.wrap(frame).order(ByteOrder.BIG_ENDIAN);
        int count = bytes.getInt();
        if (count < 1 || count > 1024 || 4L + 4L * count > frame.length) throw new IllegalArgumentException("Invalid Jupyter buffer table.");
        int[] offsets = new int[count + 1];
        for (int i = 0; i < count; i++) offsets[i] = bytes.getInt();
        offsets[count] = frame.length;
        if (offsets[0] != 4 + 4 * count) throw new IllegalArgumentException("Invalid Jupyter message offset.");
        for (int i = 0; i < count; i++) if (offsets[i] < 0 || offsets[i] > offsets[i + 1] || offsets[i + 1] > frame.length) throw new IllegalArgumentException("Invalid Jupyter buffer offsets.");
        JsonObject message = JupyterJson.parse(java.util.Arrays.copyOfRange(frame, offsets[0], offsets[1])).getAsJsonObject();
        JsonArray buffers = new JsonArray();
        for (int i = 1; i < count; i++) buffers.add(Base64.getEncoder().encodeToString(java.util.Arrays.copyOfRange(frame, offsets[i], offsets[i + 1])));
        message.add("buffers", buffers); return message;
    }
    public static byte[] encode(JsonObject incoming) {
        JsonObject message = incoming.deepCopy();
        JsonArray buffers = message.has("buffers") ? message.getAsJsonArray("buffers") : new JsonArray(); message.remove("buffers");
        byte[] json = message.toString().getBytes(StandardCharsets.UTF_8);
        java.util.List<byte[]> parts = new java.util.ArrayList<>(); parts.add(json);
        for (var buffer : buffers) parts.add(Base64.getDecoder().decode(buffer.getAsString()));
        long length = 4L + 4L * parts.size(); for (byte[] part : parts) length += part.length;
        if (length > MAX_FRAME_BYTES || parts.size() > 1024) throw new IllegalArgumentException("Jupyter message exceeds its transport limit.");
        ByteBuffer bytes = ByteBuffer.allocate((int) length).order(ByteOrder.BIG_ENDIAN); bytes.putInt(parts.size());
        int offset = 4 + 4 * parts.size(); for (byte[] part : parts) { bytes.putInt(offset); offset += part.length; }
        for (byte[] part : parts) bytes.put(part); return bytes.array();
    }
}
