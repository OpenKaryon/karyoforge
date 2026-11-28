package org.openkaryon.karyoforge.data.preview;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;
import static org.junit.Assert.*;

public final class PreviewAccessTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    private static byte[] gzip(String text) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var stream = new GZIPOutputStream(out)) { stream.write(text.getBytes(StandardCharsets.UTF_8)); }
        return out.toByteArray();
    }
    @Test public void compressedSuffixesAreRemovedOnceWithoutGuessingTheRecordFormat() {
        assertEquals("sample.vcf", PreviewFiles.sourceName("sample.vcf.gz"));
        assertEquals("sample.GFF3", PreviewFiles.sourceName("sample.GFF3.BGZIP"));
        assertEquals("sample.bed", PreviewFiles.sourceName("sample.bed.bgz"));
        assertEquals("sample.gz", PreviewFiles.sourceName("sample.gz.gz"));
        assertEquals("ordinary.txt", PreviewFiles.sourceName("ordinary.txt"));
    }
    @Test public void localByteSeekingAndSequentialGzipReplayHaveDistinctModes() throws Exception {
        var plain=files.newFile("native.log").toPath();Files.writeString(plain,"prefix\nlast\n");
        try(var access=PreviewAccess.open(plain,7,-1,()->{})){
            assertEquals(PreviewAccess.Mode.PLAIN,access.mode());
            assertEquals(-1,access.virtualOffset());
            assertEquals("last\n",new String(access.source().readAllBytes(),StandardCharsets.UTF_8));
        }
        var compressed=files.newFile("native.log.gz").toPath();byte[] source=gzip("prefix\nlast\n");Files.write(compressed,source);
        try(var access=PreviewAccess.open(compressed,7,-1,()->{})){
            assertEquals(PreviewAccess.Mode.GZIP,access.mode());
            assertEquals(-1,access.virtualOffset());
            assertEquals("last\n",new String(access.source().readAllBytes(),StandardCharsets.UTF_8));
        }
        assertArrayEquals(source,Files.readAllBytes(compressed));
    }
    @Test public void gzipReplayAndReadRejectCorruptionAndPastEndCursors() throws Exception {
        var path=files.newFile("broken.tsv.gz").toPath();
        byte[] source=gzip("saved\n");source[source.length-8]^=1;Files.write(path,source);
        try(var access=PreviewAccess.open(path,0,-1,()->{})){assertThrows(IOException.class,()->access.source().readAllBytes());}
        Files.write(path,gzip("short\n"));
        assertThrows(IOException.class,()->PreviewAccess.open(path,1000,-1,()->{}));
        assertThrows(IOException.class,()->PreviewAccess.open(path,0,0,()->{}));
        Files.delete(path);assertFalse(Files.exists(path));
    }
    @Test public void cancelledSequentialReplayClosesItsOwnedStream() throws Exception {
        var path=files.newFile("cancel.log.gz").toPath();Files.write(path,gzip("a\n".repeat(100000)));
        var calls=new AtomicInteger();
        assertThrows(CancellationException.class,()->PreviewAccess.open(path,190000,-1,()->{if(calls.incrementAndGet()>4)throw new CancellationException();}));
        Files.delete(path);assertFalse(Files.exists(path));
    }
}
