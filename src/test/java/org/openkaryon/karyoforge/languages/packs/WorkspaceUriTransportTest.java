package org.openkaryon.karyoforge.languages.packs;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.intellij.util.xmlb.XmlSerializer;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

public final class WorkspaceUriTransportTest {
    private final Path workspace = Path.of(System.getProperty("java.io.tmpdir"), "workspace with space");
    private final WorkspaceUriMapper mapper = new WorkspaceUriMapper(workspace, "/mount/project");

    @Test
    public void roundTripsWorkspaceFoldersLocationsAndEdits() {
        String local = workspace.resolve("source/счёт.php").toUri().toASCIIString();
        String server = "file:///mount/project/source/%D1%81%D1%87%D1%91%D1%82.php";
        var params = new JsonObject();
        params.addProperty("rootUri", workspace.toUri().toASCIIString());
        params.addProperty("rootPath", workspace.toString());
        params.add("workspaceFolders", JsonParser.parseString("""
                [{"uri":"%s","name":"sample"}]
                """.formatted(workspace.toUri().toASCIIString())));
        var doc = new JsonObject();
        doc.addProperty("uri", local);
        doc.addProperty("text", local);
        params.add("textDocument", doc);
        var changes = new JsonObject();
        changes.add(local, JsonParser.parseString("[]"));
        params.add("changes", changes);
        params.addProperty("targetUri", local + "?id=a%26b#L1");

        var mapped = mapper.rewrite(params, false).getAsJsonObject();
        assertEquals("file:///mount/project", mapped.get("rootUri").getAsString());
        assertEquals("/mount/project", mapped.get("rootPath").getAsString());
        assertEquals("file:///mount/project",
                mapped.getAsJsonArray("workspaceFolders").get(0).getAsJsonObject().get("uri").getAsString());
        assertEquals(server, mapped.getAsJsonObject("textDocument").get("uri").getAsString());
        assertEquals(local, mapped.getAsJsonObject("textDocument").get("text").getAsString());
        assertTrue(mapped.getAsJsonObject("changes").has(server));
        assertEquals(server + "?id=a%26b#L1", mapped.get("targetUri").getAsString());
        assertEquals(params, mapper.rewrite(mapped, true));
    }

    @Test
    public void avoidsForeignUrisAndUnsafeDecodedPaths() {
        for (String input : List.of("https://example.invalid/mount/project/one",
                "file://another/mount/project/one", "file:///mount/project-other/one",
                "file:///Mount/project/one", "file:///mount/project/../one",
                "file:///mount/project/%2e%2e/one", "file:///mount/project/a%5c..%5cone",
                "file:///mount/project/a%00b", "file:///mount/project//one")) {
            assertEquals(input, mapper.mapUri(input, true));
        }
        if (workspace.getFileSystem().getSeparator().equals("\\")) {
            for (String input : List.of("file:///mount/project/one%3Astream",
                    "file:///mount/project/..%20/one", "file:///mount/project/NUL.php",
                    "file:///mount/project/COM1.txt", "file:///mount/project/one%2E")) {
                assertEquals(input, mapper.mapUri(input, true));
            }
        }
    }

    @Test
    public void carriesUtf8AcrossSplitCoalescedAndNormalizedFrames() throws Exception {
        String phrase = "данные ☃";
        String local = workspace.resolve("one.php").toUri().toASCIIString();
        byte[] first = frame("""
                {"jsonrpc":"2.0","params":{"uri":"%s","text":"%s"}}""".formatted(local, phrase), "\r\n");
        byte[] second = frame("""
                {"jsonrpc":"2.0","params":{"uri":"%s"}}""".formatted(local), "\n");
        var combined = new ByteArrayOutputStream();
        combined.write(first);
        combined.write(second);

        var outgoing = new ByteArrayOutputStream();
        var toServer = new MappedLspFrames.ClientOutput(outgoing, mapper);
        byte[] frames = combined.toByteArray();
        for (int i = 0; i < 11; i++) toServer.write(frames[i]);
        toServer.write(frames, 11, frames.length - 11);

        var bytes = new ByteArrayInputStream(outgoing.toByteArray());
        for (int i = 0; i < 2; i++) {
            var mapped = read(bytes).getAsJsonObject("params");
            assertEquals("file:///mount/project/one.php", mapped.get("uri").getAsString());
            if (i == 0) assertEquals(phrase, mapped.get("text").getAsString());
        }
        assertEquals(-1, bytes.read());

        var toClient = new MappedLspFrames.ServerInput(new ByteArrayInputStream(outgoing.toByteArray()), mapper);
        var restored = new ByteArrayInputStream(toClient.readAllBytes());
        assertEquals(read(new ByteArrayInputStream(first)), read(restored));
        assertEquals(read(new ByteArrayInputStream(second)), read(restored));
        assertEquals(-1, restored.read());
    }

    @Test
    public void rejectsMalformedOversizedAndTruncatedFrames() {
        for (String malformed : List.of("Content-Length: 0\n\n", "Content-Length: +2\n\n{}",
                "Content-Length: 16777217\n\n", "Content-Length: 2\ncontent-length: 2\n\n{}",
                "Content-Length : 2\n\n{}", "Content-Length: 3\n\n{}", "Content-Length: 2",
                "X-Náme: x\nContent-Length: 2\n\n{}", "X: " + "a".repeat(8192))) {
            assertThrows(IOException.class, () -> new MappedLspFrames.ServerInput(
                    new ByteArrayInputStream(malformed.getBytes(StandardCharsets.UTF_8)), mapper).read());
        }
        for (String malformed : List.of("{} {}", "[]", "{bad:true}",
                "{\"items\":" + "[".repeat(129) + "0" + "]".repeat(129) + "}")) {
            var writer = new MappedLspFrames.ClientOutput(new ByteArrayOutputStream(), mapper);
            assertThrows(IOException.class, () -> writer.write(frame(malformed, "\r\n")));
        }
        byte[] invalidUtf8 = "Content-Length: 1\n\nx".getBytes(StandardCharsets.US_ASCII);
        invalidUtf8[invalidUtf8.length - 1] = (byte) 0xff;
        assertThrows(IOException.class, () -> new MappedLspFrames.ServerInput(
                new ByteArrayInputStream(invalidUtf8), mapper).read());
    }

    @Test
    public void extendedProfilePersistsTheRootAndAcceptsOlderSettings() {
        var profile = new LanguagePackSettings.Profile();
        var legacyXml = XmlSerializer.serialize(profile);
        assertEquals("", XmlSerializer.deserialize(legacyXml, LanguagePackSettings.Profile.class).serverWorkspaceRoot);

        profile.serverWorkspaceRoot = "/project with space";
        profile.validate();
        var restored = XmlSerializer.deserialize(XmlSerializer.serialize(profile), LanguagePackSettings.Profile.class);
        assertEquals(profile, restored);
        assertEquals(profile.hashCode(), restored.hashCode());
        for (String bad : List.of("workspace", "/", "/bad//child", "/bad/../child", "/bad\\child", "/bad\nfolder")) {
            restored.serverWorkspaceRoot = bad;
            assertThrows(IllegalArgumentException.class, restored::validate);
        }
    }

    private static byte[] frame(String json, String separator) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        var output = new ByteArrayOutputStream();
        output.write(("Content-Length: " + body.length + separator + separator).getBytes(StandardCharsets.US_ASCII));
        output.write(body);
        return output.toByteArray();
    }

    private static JsonObject read(ByteArrayInputStream input) throws IOException {
        var line = new ByteArrayOutputStream();
        for (int value; (value = input.read()) >= 0 && value != '\n'; ) line.write(value);
        String header = line.toString(StandardCharsets.US_ASCII).strip();
        assertTrue(header.startsWith("Content-Length: "));
        int length = Integer.parseInt(header.substring("Content-Length: ".length()));
        int separator = input.read();
        if (separator == '\r') separator = input.read();
        assertEquals('\n', separator);
        byte[] payload = input.readNBytes(length);
        assertEquals(length, payload.length);
        return JsonParser.parseString(new String(payload, StandardCharsets.UTF_8)).getAsJsonObject();
    }
}
