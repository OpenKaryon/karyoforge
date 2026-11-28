package org.openkaryon.karyoforge.data.preview;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public final class LogPreviewReaderTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    private Path file(String text) throws IOException { return Files.writeString(files.newFile().toPath(), text); }
    private PreviewReader.Page readTail(Path path) throws IOException {
        var reader = new LogPreviewReader();
        return reader.read(path, reader.tail(path, () -> {}), () -> {});
    }

    @Test public void linePagesPreserveOffsetsEndingsUnicodeAndBlankRecords() throws Exception {
        var path = file("alpha\r\n\nβ\rfinal");
        var page = new LogPreviewReader().read(path, null, () -> {});
        assertEquals(4, page.rows().size());
        assertEquals("1", page.rows().get(0).values().getFirst());
        assertEquals("", page.rows().get(1).values().get(1));
        assertEquals("β", page.rows().get(2).values().get(1));
        assertEquals(7, page.rows().get(1).offset());
        assertEquals(8, page.rows().get(2).offset());
        assertEquals(11, page.rows().get(3).offset());
        assertEquals("4", page.rows().get(3).values().getFirst());
    }

    @Test public void lineNumbersContinueAcrossExactRecordPages() throws Exception {
        var path = file("line\n".repeat(201));
        var reader = new LogPreviewReader();
        var first = reader.read(path, null, () -> {});
        var next = reader.read(path, first.next(), () -> {});
        assertEquals(200, first.rows().size());
        assertEquals(1000, next.rows().getFirst().offset());
        assertEquals("201", next.rows().getFirst().values().getFirst());
        assertNull(next.next());
    }

    @Test public void clippedLinesConsumeTheirFullBytesAndKeepUnicodeBoundaries() throws Exception {
        var path = file("λ".repeat(5000) + "\nlast\n");
        var page = new LogPreviewReader().read(path, null, () -> {});
        assertEquals("λ".repeat(2048), page.rows().getFirst().values().get(1));
        assertTrue(page.rows().getFirst().warnings().toString().contains("clipped"));
        assertEquals(10001, page.rows().get(1).offset());
        assertEquals("last", page.rows().get(1).values().get(1));
        assertEquals(Files.size(path), page.scannedBytes());
    }

    @Test public void smallBomAndEmptyTailSnapshotsKeepTheirWindowMetadata() throws Exception {
        var page = readTail(file("\ufefffirst\nsecond\n"));
        assertEquals(3, page.rows().getFirst().offset());
        assertEquals("1", page.rows().getFirst().values().getFirst());
        assertTrue(page.header().metadata().toString().contains("Tail window"));
        var empty = readTail(file(""));
        assertTrue(empty.rows().isEmpty());
        assertTrue(empty.header().metadata().toString().contains("Tail window"));
        assertNull(empty.next());
    }

    private static String window(int length) { return "ready\n" + "x".repeat(length - 6 - 5) + "\nlast"; }

    @Test public void exactNewlineBoundariesDoNotDiscardACompleteFirstLine() throws Exception {
        for (String ending : new String[]{"\n", "\r", "\r\n"}) {
            String prefix = "discarded" + ending;
            var page = readTail(file(prefix + window(65536)));
            assertEquals(prefix.length(), page.rows().getFirst().offset());
            assertEquals("ready", page.rows().getFirst().values().get(1));
            assertEquals("1", page.rows().getFirst().values().getFirst());
        }
    }

    @Test public void aBoundaryBetweenCrAndLfSkipsOnlyTheRemainingLf() throws Exception {
        String prefix = "discarded\r";
        var page = readTail(file(prefix + "\n" + window(65535)));
        assertEquals(prefix.length() + 1, page.rows().getFirst().offset());
        assertEquals("ready", page.rows().getFirst().values().get(1));
    }

    @Test public void aBoundaryAtCrConsumesTheCompleteCrLfPair() throws Exception {
        String prefix = "discarded";
        var page = readTail(file(prefix + "\r\n" + window(65534)));
        assertEquals(prefix.length() + 2, page.rows().getFirst().offset());
        assertEquals("ready", page.rows().getFirst().values().get(1));
    }

    @Test public void aBoundaryInsideUtf8SkipsThePartialLineBeforeDecoding() throws Exception {
        byte[] prefix = "prefixλ".getBytes(StandardCharsets.UTF_8);
        byte[] partial = "cut line\n".getBytes(StandardCharsets.UTF_8);
        byte[] suffix = window(65536 - 1 - partial.length).getBytes(StandardCharsets.UTF_8);
        byte[] source = new byte[prefix.length + partial.length + suffix.length];
        System.arraycopy(prefix, 0, source, 0, prefix.length);
        System.arraycopy(partial, 0, source, prefix.length, partial.length);
        System.arraycopy(suffix, 0, source, prefix.length + partial.length, suffix.length);
        var path = files.newFile().toPath();
        Files.write(path, source);
        var page = readTail(path);
        assertEquals(prefix.length + partial.length, page.rows().getFirst().offset());
        assertEquals("ready", page.rows().getFirst().values().get(1));
        assertArrayEquals(source, Files.readAllBytes(path));
    }

    @Test public void anEntirelyPartialFinalLineProducesNoInventedRecord() throws Exception {
        var path = file("x".repeat(70000));
        var page = readTail(path);
        assertEquals(Files.size(path), page.start().offset());
        assertTrue(page.rows().isEmpty());
        assertNull(page.next());
    }

    @Test public void tailDoesNotDecodeTheLargePrefixOutsideItsWindow() throws Exception {
        var path = files.newFile().toPath();
        try (var writer = new RandomAccessFile(path.toFile(), "rw")) {
            writer.write(0xff);
            writer.seek(128L * 1024 * 1024);
            writer.write("\nowned end\n".getBytes(StandardCharsets.UTF_8));
        }
        var page = readTail(path);
        assertEquals(1, page.rows().size());
        assertEquals("owned end", page.rows().getFirst().values().get(1));
        assertEquals(10, page.scannedBytes());
    }

    @Test public void appendedLogsRequireANewSnapshotAndDoNotMutateTheOldOne() throws Exception {
        var path = file("first\n");
        var reader = new LogPreviewReader();
        var old = reader.tail(path, () -> {});
        Files.writeString(path, "first\nsecond\n");
        assertThrows(IOException.class, () -> reader.read(path, old, () -> {}));
        var current = readTail(path);
        assertEquals(2, current.rows().size());
        assertEquals(6, old.stamp().size());
    }

    @Test public void cancellationClosesTailAndReadChannels() throws Exception {
        var path = file("source\n".repeat(12000));
        var reader = new LogPreviewReader();
        var calls = new AtomicInteger();
        assertThrows(CancellationException.class, () -> reader.tail(path, () -> { if (calls.incrementAndGet() > 1) throw new CancellationException(); }));
        calls.set(0);
        assertThrows(CancellationException.class, () -> reader.read(path, null, () -> { if (calls.incrementAndGet() > 2) throw new CancellationException(); }));
        Files.delete(path);
        assertFalse(Files.exists(path));
    }

    @Test public void invalidTextInTheSelectedWindowStillFails() throws Exception {
        var path = files.newFile().toPath();
        Files.write(path, new byte[]{0, '\n'});
        assertThrows(IOException.class, () -> readTail(path));
        Files.write(path, new byte[]{(byte) 0xff, '\n'});
        assertThrows(IOException.class, () -> readTail(path));
    }

    @Test public void ordinaryDelimitedReadersDoNotAcquireATailAction() throws Exception {
        var reader = new DelimitedPreviewReader(true);
        assertFalse(reader.supportsTail());
        assertThrows(IOException.class, () -> reader.tail(file("a,b\n"), () -> {}));
    }
}
