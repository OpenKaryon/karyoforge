package org.openkaryon.karyoforge.data.preview;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public final class CompressedPreviewReaderTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    private Path source(String suffix, byte[] bytes) throws IOException { return Files.write(files.newFile("owned-"+System.nanoTime()+suffix).toPath(),bytes); }
    private Path source(String suffix,String text) throws IOException {
        byte[] bytes=text.getBytes(StandardCharsets.UTF_8);
        return source(suffix,suffix.endsWith(".gz")?CompressedPreviewFixtures.gzip(bytes):CompressedPreviewFixtures.bgzf(bytes,17));
    }
    @Test public void csvPagesPreserveBomQuotedNewlinesAndLiteralValuesForGzipAndBgzf() throws Exception {
        String text="\ufeffid,value\r\n"+"01,\"β\r\nliteral\"\r\n".repeat(201);
        var reader=new DelimitedPreviewReader(true);
        for(String suffix:new String[]{".csv.gz",".csv.bgzip"}){
            var path=source(suffix,text);byte[] original=Files.readAllBytes(path);
            var first=reader.read(path,null,()->{});var next=reader.read(path,first.next(),()->{});
            assertEquals(200,first.rows().size());assertEquals("β\r\nliteral",first.rows().getFirst().values().get(1));
            assertEquals("01",next.rows().getFirst().values().getFirst());assertEquals(201,next.rows().getFirst().number());
            assertEquals(next.rows().getFirst().offset(),first.next().offset());assertNull(next.next());
            assertEquals(first.rows(),reader.read(path,first.start(),()->{}).rows());
            assertEquals(suffix.endsWith(".gz")?"Gzip sequential decompression":"BGZF block seek",first.accessMode());
            assertTrue(suffix.endsWith(".gz")?first.next().virtualOffset()==-1:first.next().virtualOffset()>=0);
            assertArrayEquals(original,Files.readAllBytes(path));
        }
    }
    @Test public void bgzfNextUsesItsVirtualCursorWithoutReplayingACorruptEarlierBlock() throws Exception {
        String header="id\tvalue\n";String row="001\tliteral\n";
        byte[] first=CompressedPreviewFixtures.block((header+row.repeat(200)).getBytes(StandardCharsets.UTF_8),false);
        byte[] second=CompressedPreviewFixtures.block(row.getBytes(StandardCharsets.UTF_8),false);
        var packed=new java.io.ByteArrayOutputStream();packed.write(first);packed.write(second);packed.write(CompressedPreviewFixtures.block(new byte[0],false));
        var path=source(".tsv.bgz",packed.toByteArray());
        var reader=new DelimitedPreviewReader(false);var page=reader.read(path,null,()->{});
        assertEquals(200,page.rows().size());assertTrue(page.next().virtualOffset()>=((long)first.length<<16));
        // A separate source with a corrupt prefix and its own current stamp proves the seek scope.
        byte[] changed=packed.toByteArray();changed[first.length-8]^=1;var isolated=source(".tsv.bgz",changed);
        var cursor=new PreviewReader.Cursor(page.next().offset(),201,page.next().header(),PreviewReader.stamp(isolated),page.next().virtualOffset());
        var selected=reader.read(isolated,cursor,()->{});
        assertEquals(1,selected.rows().size());assertEquals("001",selected.rows().getFirst().values().getFirst());
        assertThrows(IOException.class,()->reader.read(isolated,null,()->{}));
    }
    @Test public void logCompressedPagesHaveNoTailAndKeepDecodedByteOffsets() throws Exception {
        for(String suffix:new String[]{".log.gz",".out.bgz",".err.bgzip"}){
            var path=source(suffix,"one\r\n\nβ\n");var reader=new LogPreviewReader(false);
            var page=reader.read(path,null,()->{});assertEquals(3,page.rows().size());
            assertEquals(5,page.rows().get(1).offset());assertEquals(6,page.rows().get(2).offset());
            assertEquals("β",page.rows().get(2).values().get(1));assertFalse(reader.supportsTail());
            assertThrows(IOException.class,()->reader.tail(path,()->{}));
            assertThrows(IOException.class,()->new LogPreviewReader().tail(path,()->{}));
        }
    }
    @Test public void bomLookaheadAcrossSingleByteBlocksDoesNotConsumeAnOrdinaryLeadingCharacter() throws Exception {
        for(boolean bom:new boolean[]{false,true}){
            String text=(bom?"\ufeffid":"\uf900")+"\tvalue\n1\tλ\n";
            byte[] decoded=text.getBytes(StandardCharsets.UTF_8);
            var path=source(".tsv.bgz",CompressedPreviewFixtures.bgzf(decoded,1));
            var page=new DelimitedPreviewReader(false).read(path,null,()->{});
            assertEquals(bom?"id":"\uf900",page.columns().getFirst());
            assertEquals("λ",page.rows().getFirst().values().get(1));
            assertEquals(decoded.length,page.scannedBytes());
        }
    }
    @Test public void strictUtf8ValidationContinuesAcrossBgzfBlocksAndRetainedPrefixes() throws Exception {
        var valid=source(".log.bgz","λ".repeat(5000)+"\nlast\n");
        var page=new LogPreviewReader(false).read(valid,null,()->{});
        assertEquals("λ".repeat(2048),page.rows().getFirst().values().get(1));assertEquals(10001,page.rows().get(1).offset());
        byte[] bad=new byte[10001];java.util.Arrays.fill(bad,(byte)'x');bad[9999]=(byte)0xff;bad[10000]='\n';
        var path=source(".log.bgz",CompressedPreviewFixtures.bgzf(bad,17));
        assertThrows(IOException.class,()->new LogPreviewReader(false).read(path,null,()->{}));
    }
    @Test public void compressedSnapshotsRejectChangedSourceAndReleaseCancelledStreams() throws Exception {
        var path=source(".tsv.gz","id\tvalue\n"+"1\tx\n".repeat(201));var reader=new DelimitedPreviewReader(false);
        var first=reader.read(path,null,()->{});Files.write(path,CompressedPreviewFixtures.gzip("changed\n".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IOException.class,()->reader.read(path,first.next(),()->{}));
        var calls=new AtomicInteger();
        assertThrows(CancellationException.class,()->reader.read(path,null,()->{if(calls.incrementAndGet()>2)throw new CancellationException();}));
        Files.delete(path);assertFalse(Files.exists(path));
    }
}
