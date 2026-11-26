package org.openkaryon.karyoforge.languages.packs;

import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.regex.Pattern;

final class MappedLspFrames {
    private static final int MAX_HEADER = 8 * 1024;
    private static final int MAX_PAYLOAD = 16 * 1024 * 1024;
    private static final Pattern HEADER_NAME = Pattern.compile("[!#$%&'*+.^_|~0-9A-Za-z-]+");
    private static final Pattern DECIMAL = Pattern.compile("[0-9]+");

    private MappedLspFrames() {}

    private static byte[] map(byte[] payload, WorkspaceUriMapper mapper, boolean toClient) throws IOException {
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(payload)).toString();
        try (var reader = new JsonReader(new StringReader(text))) {
            reader.setStrictness(Strictness.STRICT);
            reader.setNestingLimit(128);
            var message = JsonParser.parseReader(reader);
            if (!message.isJsonObject() || reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IOException("A mapped LSP message must contain one JSON object.");
            }
            byte[] translated = mapper.rewrite(message, toClient).toString().getBytes(StandardCharsets.UTF_8);
            if (translated.length > MAX_PAYLOAD) throw new IOException("Mapped LSP message exceeds 16 MiB.");
            return translated;
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid JSON in mapped LSP message.", invalid);
        }
    }

    private static byte[] contentLength(int size) {
        return ("Content-Length: " + size + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
    }

    private static final class Header {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private int tail;

        int append(int next) throws IOException {
            if (bytes.size() >= MAX_HEADER) throw new IOException("LSP header exceeds 8 KiB.");
            if (next != '\r' && next != '\n' && next != '\t' && (next < 32 || next > 126)) {
                throw new IOException("LSP header must contain ASCII text.");
            }
            bytes.write(next);
            tail = (tail << 8) | next;
            // The IDE process handler can normalize stdout CRLF separators to LF.
            if ((tail & 0xffffff) != 0x0a0d0a && (tail & 0xffff) != 0x0a0a) return 0;

            int length = 0;
            for (String line : bytes.toString(StandardCharsets.US_ASCII).split("\\r?\\n")) {
                int colon = line.indexOf(':');
                if (colon < 1 || !HEADER_NAME.matcher(line.substring(0, colon)).matches()) {
                    throw new IOException("Invalid LSP header.");
                }
                if (!line.substring(0, colon).equalsIgnoreCase("Content-Length")) continue;
                if (length > 0) throw new IOException("Duplicate LSP Content-Length.");
                String decimal = line.substring(colon + 1).trim();
                try {
                    if (DECIMAL.matcher(decimal).matches()) length = Integer.parseInt(decimal);
                } catch (NumberFormatException badLength) {
                    throw new IOException("Invalid LSP Content-Length.", badLength);
                }
                if (length < 1 || length > MAX_PAYLOAD) throw new IOException("LSP Content-Length must be 1 byte to 16 MiB.");
            }
            if (length == 0) throw new IOException("Missing LSP Content-Length.");
            bytes.reset();
            tail = 0;
            return length;
        }

        boolean isEmpty() {
            return bytes.size() == 0;
        }
    }

    static final class ServerInput extends InputStream {
        private final InputStream source;
        private final WorkspaceUriMapper mapper;
        private ByteArrayInputStream translated = new ByteArrayInputStream(new byte[0]);

        ServerInput(InputStream source, WorkspaceUriMapper mapper) {
            this.source = source;
            this.mapper = mapper;
        }

        private boolean prepareFrame() throws IOException {
            if (translated.available() > 0) return true;
            var header = new Header();
            int length = 0;
            while (length == 0) {
                int next = source.read();
                if (next < 0) {
                    if (header.isEmpty()) return false;
                    throw new IOException("Truncated LSP header.");
                }
                length = header.append(next);
            }
            byte[] payload = source.readNBytes(length);
            if (payload.length != length) throw new IOException("Truncated LSP payload.");
            byte[] body = map(payload, mapper, true);
            byte[] prefix = contentLength(body.length);
            byte[] frame = new byte[prefix.length + body.length];
            System.arraycopy(prefix, 0, frame, 0, prefix.length);
            System.arraycopy(body, 0, frame, prefix.length, body.length);
            translated = new ByteArrayInputStream(frame);
            return true;
        }

        @Override
        public int read() throws IOException {
            return prepareFrame() ? translated.read() : -1;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            if (length == 0) return 0;
            return prepareFrame() ? translated.read(bytes, offset, length) : -1;
        }

        @Override
        public void close() throws IOException {
            source.close();
        }
    }

    static final class ClientOutput extends OutputStream {
        private final OutputStream destination;
        private final WorkspaceUriMapper mapper;
        private final Header header = new Header();
        private byte[] payload;
        private int written;

        ClientOutput(OutputStream destination, WorkspaceUriMapper mapper) {
            this.destination = destination;
            this.mapper = mapper;
        }

        @Override
        public synchronized void write(int value) throws IOException {
            if (payload == null) {
                int length = header.append(value & 0xff);
                if (length > 0) payload = new byte[length];
            } else {
                payload[written++] = (byte) value;
                flushFrame();
            }
        }

        @Override
        public synchronized void write(byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            int end = offset + length;
            while (offset < end) {
                if (payload == null) {
                    write(bytes[offset++]);
                } else {
                    int chunk = Math.min(payload.length - written, end - offset);
                    System.arraycopy(bytes, offset, payload, written, chunk);
                    written += chunk;
                    offset += chunk;
                    flushFrame();
                }
            }
        }

        private void flushFrame() throws IOException {
            if (written != payload.length) return;
            byte[] complete = payload;
            payload = null;
            written = 0;
            byte[] body = map(complete, mapper, false);
            destination.write(contentLength(body.length));
            destination.write(body);
            destination.flush();
        }

        @Override
        public synchronized void flush() throws IOException {
            destination.flush();
        }

        @Override
        public synchronized void close() throws IOException {
            destination.close();
        }
    }
}
