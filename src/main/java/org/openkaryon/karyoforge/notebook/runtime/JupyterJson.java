package org.openkaryon.karyoforge.notebook.runtime;

import com.google.gson.*;
import com.google.gson.stream.*;
import java.io.*;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.*;

/** Strict bounded protocol JSON: reject replacement decoding, duplicate keys and excessive nesting. */
final class JupyterJson {
    private JupyterJson() {}
    static JsonElement parse(byte[] bytes) {
        try { return parse(StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()); }
        catch (CharacterCodingException invalid) { throw new IllegalArgumentException("Jupyter response is not valid UTF-8.", invalid); }
    }
    static JsonElement parse(String text) {
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            reader.setStrictness(Strictness.STRICT);
            JsonElement value = read(reader, 0, new int[]{0});
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("Trailing Jupyter JSON.");
            return value;
        } catch (IOException | NumberFormatException invalid) { throw new IllegalArgumentException("Malformed Jupyter JSON.", invalid); }
    }
    private static JsonElement read(JsonReader reader, int depth, int[] nodes) throws IOException {
        if (depth > 64 || ++nodes[0] > 250_000) throw new IOException("Jupyter JSON complexity limit exceeded.");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> { JsonObject object = new JsonObject(); reader.beginObject(); while (reader.hasNext()) { String key = reader.nextName(); if (object.has(key)) throw new IOException("Duplicate Jupyter JSON field."); object.add(key, read(reader, depth + 1, nodes)); } reader.endObject(); yield object; }
            case BEGIN_ARRAY -> { JsonArray array = new JsonArray(); reader.beginArray(); while (reader.hasNext()) array.add(read(reader, depth + 1, nodes)); reader.endArray(); yield array; }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NULL -> { reader.nextNull(); yield JsonNull.INSTANCE; }
            default -> throw new IOException("Expected a Jupyter JSON value.");
        };
    }
}
