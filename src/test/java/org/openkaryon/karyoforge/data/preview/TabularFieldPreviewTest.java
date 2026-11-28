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

public final class TabularFieldPreviewTest {
    @Rule public TemporaryFolder files=new TemporaryFolder();
    private Path file(String text)throws IOException{return Files.writeString(files.newFile().toPath(),text);}
    @Test public void longFieldsConsumeTheirFullSourceAndKeepExactFollowingOffsets()throws Exception{
        String row="01,"+"λ".repeat(50000)+"\n";var path=file("id,value\n"+row+"02,last\n");
        var page=new DelimitedPreviewReader(true).read(path,null,()->{});
        assertEquals(2,page.rows().size());assertEquals("λ".repeat(2048),page.rows().getFirst().values().get(1));
        assertTrue(page.rows().getFirst().warnings().toString().contains("complete record"));
        assertEquals(("id,value\n"+row).getBytes(StandardCharsets.UTF_8).length,page.rows().get(1).offset());
    }
    @Test public void wideColumnsAreOmittedWithCountsInsteadOfRefusingTheRecord()throws Exception{
        String header=java.util.stream.IntStream.range(0,300).mapToObj(n->"field"+n).collect(java.util.stream.Collectors.joining("\t"));
        String row="x\t".repeat(299)+"last\n";var path=file(header+"\n"+row.repeat(201));
        var reader=new DelimitedPreviewReader(false);var first=reader.read(path,null,()->{});var next=reader.read(path,first.next(),()->{});
        assertEquals(256,first.columns().size());assertEquals(256,first.rows().getFirst().values().size());
        assertTrue(first.rows().getFirst().warnings().toString().contains("300 fields"));
        assertTrue(first.header().warnings().toString().contains("300 fields"));assertTrue(next.warnings().toString().contains("300 fields"));
        assertEquals(201,next.rows().getFirst().number());
    }
    @Test public void questionableCsvQuotesRemainLiteralWithExplicitWarnings()throws Exception{
        var page=new DelimitedPreviewReader(true).read(file("id,value\n1,a\"b\n2,\"x\"tail\n3,\"\"\n"),null,()->{});
        assertEquals("a\"b",page.rows().getFirst().values().get(1));assertTrue(page.rows().getFirst().warnings().toString().contains("unquoted"));
        assertEquals("xtail",page.rows().get(1).values().get(1));assertTrue(page.rows().get(1).warnings().toString().contains("after a closing"));
        assertEquals("",page.rows().get(2).values().get(1));
    }
    @Test public void blankLinesDoNotShiftActualRecordOffsetsOrDiscardQuotedEmptyValues()throws Exception{
        var page=new DelimitedPreviewReader(true).read(file("header\n\n\"\"\nlast\n"),null,()->{});
        assertEquals(2,page.rows().size());assertEquals(8,page.rows().getFirst().offset());assertEquals("",page.rows().getFirst().values().getFirst());
        assertEquals(11,page.rows().get(1).offset());assertEquals(2,page.rows().get(1).number());
    }
    @Test public void clippedHeaderWarningsRemainSnapshotLocalAndUtf8PrefixesStayComplete()throws Exception{
        String name="a"+"λ".repeat(5000);var large=file(name+"\n"+"x\n".repeat(201));var reader=new DelimitedPreviewReader(true);
        var first=reader.read(large,null,()->{});assertEquals("a"+"λ".repeat(2047),first.columns().getFirst());
        assertTrue(first.warnings().toString().contains("4 KiB"));assertTrue(reader.read(large,first.next(),()->{}).warnings().toString().contains("4 KiB"));
        assertEquals(first,reader.read(large,first.start(),()->{}));
        assertTrue(reader.read(file("id\n1\n"),null,()->{}).warnings().isEmpty());
    }
    @Test public void invalidSourceBeyondTheDisplayedPrefixAndUnclosedQuotesStillFail()throws Exception{
        var path=files.newFile().toPath();byte[] text=("header\n"+"x".repeat(10000)+"\n").getBytes(StandardCharsets.UTF_8);text[text.length-2]=(byte)0xff;Files.write(path,text);
        assertThrows(IOException.class,()->new DelimitedPreviewReader(true).read(path,null,()->{}));
        Files.writeString(path,"header\n\"never closed\n");assertThrows(IOException.class,()->new DelimitedPreviewReader(true).read(path,null,()->{}));
    }
    @Test public void cancellationDuringLongFieldsClosesTheChannel()throws Exception{
        var path=file("header\n"+"x".repeat(200000));var calls=new AtomicInteger();
        assertThrows(CancellationException.class,()->new DelimitedPreviewReader(true).read(path,null,()->{if(calls.incrementAndGet()>5)throw new CancellationException();}));
        Files.delete(path);assertFalse(Files.exists(path));
    }
    @Test public void numericAndMissingLookingValuesRemainStrings()throws Exception{
        var page=new DelimitedPreviewReader(true).read(file("id,value\n0001,NA\n0002,null\n0003,nan\n"),null,()->{});
        assertEquals("0001",page.rows().getFirst().values().getFirst());assertEquals("NA",page.rows().getFirst().values().get(1));
        assertEquals("null",page.rows().get(1).values().get(1));assertEquals("nan",page.rows().get(2).values().get(1));
    }
}
