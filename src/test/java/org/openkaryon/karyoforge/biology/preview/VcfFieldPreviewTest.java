package org.openkaryon.karyoforge.biology.preview;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.Assert.*;

public final class VcfFieldPreviewTest {
    private static final String HEADER="#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\n";
    private static final String ROW="chr1\t0004\t.\tA\tC\t.\tPASS\tNote=literal%20value\n";
    @Rule public TemporaryFolder files=new TemporaryFolder();
    private Path file(String text)throws IOException{return Files.writeString(files.newFile().toPath(),text);}
    @Test public void standardHeadersAndLiteralValuesRemainUnchanged()throws Exception{
        String source="##fileformat=VCFv4.3\n"+HEADER+ROW;var path=file(source);
        var page=new VcfPreviewReader().read(path,null,()->{});
        assertEquals("#CHROM",page.columns().getFirst());assertEquals("0004",page.rows().getFirst().values().get(1));
        assertEquals("Note=literal%20value",page.rows().getFirst().values().get(7));
        assertTrue(page.warnings().isEmpty());assertTrue(page.rows().getFirst().warnings().isEmpty());
        assertTrue(page.header().metadata().contains(HEADER.stripTrailing()));assertEquals(source,Files.readString(path));
    }
    @Test public void missingHeadersShortRowsAndInvalidPositionsHaveVisibleWarnings()throws Exception{
        var page=new VcfPreviewReader().read(file(ROW+"chr1\tzero\nchr1\t0\t.\tA\tC\t.\t.\t.\n"),null,()->{});
        assertEquals(3,page.rows().size());assertTrue(page.warnings().toString().contains("no #CHROM"));
        assertEquals("zero",page.rows().get(1).values().get(1));assertTrue(page.rows().get(1).warnings().toString().contains("at least 8"));
        assertTrue(page.rows().get(2).warnings().toString().contains("positive integer"));
    }
    @Test public void longInfoIsClippedAndTheFollowingRecordRemainsByteAligned()throws Exception{
        String first="chr1\t7\t.\tA\tC\t.\tPASS\t"+"λ".repeat(50000)+"\n";
        var page=new VcfPreviewReader().read(file(HEADER+first+ROW),null,()->{});
        assertEquals(2,page.rows().size());assertEquals("λ".repeat(2048),page.rows().getFirst().values().get(7));
        assertTrue(page.rows().getFirst().warnings().toString().contains("complete record"));
        assertEquals((HEADER+first).getBytes(StandardCharsets.UTF_8).length,page.rows().get(1).offset());
    }
    @Test public void laterHeadersDoNotLeakIntoAnEarlierPageOrAnotherSource()throws Exception{
        var path=file(HEADER+ROW.repeat(200)+"##later=owned\n"+HEADER.stripTrailing()+"\tFORMAT\tsample\n"+ROW.stripTrailing()+"\tGT\t0/1\n");
        var reader=new VcfPreviewReader();var first=reader.read(path,null,()->{});var next=reader.read(path,first.next(),()->{});
        assertEquals(8,first.columns().size());assertEquals(10,next.columns().size());
        assertTrue(next.header().metadata().contains("##later=owned"));assertFalse(first.header().metadata().contains("##later=owned"));
        assertEquals(first,reader.read(path,first.start(),()->{}));
        assertEquals(8,reader.read(file(HEADER+ROW),null,()->{}).columns().size());
    }
    @Test public void questionableColumnDeclarationsAreRetainedAndExplained()throws Exception{
        var page=new VcfPreviewReader().read(file("#CHROM\tNAME\nchr1\tvalue\n"),null,()->{});
        assertEquals(java.util.List.of("#CHROM","NAME"),page.columns());
        assertTrue(page.warnings().toString().contains("eight standard columns"));assertEquals("value",page.rows().getFirst().values().get(1));
        var samples=new VcfPreviewReader().read(file(HEADER.stripTrailing()+"\tFORMAT\n"+ROW.stripTrailing()+"\tGT\n"),null,()->{});
        assertTrue(samples.warnings().toString().contains("nonempty sample names"));
    }
    @Test public void wideSampleHeadersRetainBoundedColumnsAndActualCounts()throws Exception{
        String samples=java.util.stream.IntStream.range(0,291).mapToObj(n->"sample"+n).collect(java.util.stream.Collectors.joining("\t"));
        String calls=java.util.Collections.nCopies(291,"0/1").stream().collect(java.util.stream.Collectors.joining("\t"));
        var page=new VcfPreviewReader().read(file(HEADER.stripTrailing()+"\tFORMAT\t"+samples+"\n"+ROW.stripTrailing()+"\tGT\t"+calls+"\n"),null,()->{});
        assertEquals(256,page.columns().size());assertEquals(256,page.rows().getFirst().values().size());
        assertTrue(page.header().warnings().toString().contains("300 fields"));
        assertTrue(page.rows().getFirst().warnings().toString().contains("300 fields"));
        assertEquals("0/1",page.rows().getFirst().values().get(255));
    }
    @Test public void utf8BeyondClippedInfoAndMetadataIsStillValidated()throws Exception{
        var path=files.newFile().toPath();
        byte[] info=(HEADER+ROW.stripTrailing()+"x".repeat(10000)+"\n").getBytes(StandardCharsets.UTF_8);info[info.length-2]=(byte)0xff;Files.write(path,info);
        assertThrows(IOException.class,()->new VcfPreviewReader().read(path,null,()->{}));
        byte[] meta=("##long="+"x".repeat(10000)+"\n"+HEADER+ROW).getBytes(StandardCharsets.UTF_8);meta[10005]=(byte)0xff;Files.write(path,meta);
        assertThrows(IOException.class,()->new VcfPreviewReader().read(path,null,()->{}));
        Files.delete(path);assertFalse(Files.exists(path));
    }
}
