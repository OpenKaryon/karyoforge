package org.openkaryon.karyoforge.biology.preview;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openkaryon.karyoforge.data.preview.CompressedPreviewFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;
import static org.junit.Assert.*;

public final class SequencePreviewParityTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    private Path file(String text)throws IOException{return Files.writeString(files.newFile().toPath(),text);}
    @Test public void fastaCountsCompleteNonWhitespaceSymbolsAndGcWhileKeepingEmptyRecords()throws Exception{
        var path=file("\n>rna description\nAcgN *-?\t\n>empty\n\n");
        var page=new FastaPreviewReader().read(path,null,()->{});
        assertEquals(2,page.rows().size());assertEquals(1,page.rows().getFirst().offset());
        assertEquals(java.util.List.of("rna","description","7","28.57","AcgN*-?"),page.rows().getFirst().values());
        assertTrue(page.rows().getFirst().warnings().isEmpty());
        assertEquals("0",page.rows().get(1).values().get(2));assertEquals("",page.rows().get(1).values().get(3));
        assertTrue(page.rows().get(1).warnings().toString().contains("Empty FASTA"));
    }
    @Test public void nonstandardSequenceSymbolsAreWarnedAndShownLiterally()throws Exception{
        var row=new FastaPreviewReader().read(file(">sample\nAC1?\n"),null,()->{}).rows().getFirst();
        assertEquals("AC1?",row.values().get(4));assertEquals("25.00",row.values().get(3));
        assertTrue(row.warnings().toString().contains("outside letters"));
    }
    @Test public void longDefinitionsAreClippedWithoutLosingTheNextExactRecordOffset()throws Exception{
        String first=">"+"x".repeat(30000)+"\nACGT\n";
        var page=new FastaPreviewReader().read(file(first+">next\nG\n"),null,()->{});
        assertEquals(4095,page.rows().getFirst().values().getFirst().length());
        assertTrue(page.rows().getFirst().warnings().toString().contains("Long definition"));
        assertEquals(first.length(),page.rows().get(1).offset());assertEquals("next",page.rows().get(1).values().getFirst());
    }
    @Test public void fastqKeepsWrappedRawQualitiesAndDoesNotMistakeTheirMarkersForHeaders()throws Exception{
        var page=new FastqPreviewReader().read(file("@one desc\nAC\nGT\n+one desc\n@+\nI!\n@next\nA\n+\n!\n"),null,()->{});
        assertEquals(2,page.rows().size());assertEquals("@+I!",page.rows().getFirst().values().get(4));
        assertTrue(page.rows().getFirst().warnings().isEmpty());assertEquals("next",page.rows().get(1).values().getFirst());
    }
    @Test public void repeatedDefinitionsAndNonprintableQualitiesProduceWarningsWithoutChangingCounts()throws Exception{
        String source="@sample\nAC G\n+different\nI\t I\n";var path=file(source);
        var row=new FastqPreviewReader().read(path,null,()->{}).rows().getFirst();
        assertEquals("4",row.values().get(2));assertEquals("AC G",row.values().get(3));assertEquals("I\t I",row.values().get(4));
        assertTrue(row.warnings().toString().contains("Repeated + definition"));
        assertTrue(row.warnings().toString().contains("non-sequence characters"));
        assertTrue(row.warnings().toString().contains("outside printable ASCII"));assertEquals(source,Files.readString(path));
    }
    @Test public void emptyFastqDoesNotConsumeTheFollowingHeader()throws Exception{
        var page=new FastqPreviewReader().read(file("@empty\n+\n@next\nA\n+\nI\n"),null,()->{});
        assertEquals(2,page.rows().size());assertEquals("0",page.rows().getFirst().values().get(2));
        assertTrue(page.rows().getFirst().warnings().toString().contains("Empty FASTQ"));
        assertEquals("next",page.rows().get(1).values().getFirst());
    }
    @Test public void structurallyBrokenFastqStillFailsAndClosesItsStream()throws Exception{
        for(String text:new String[]{"@x\nAC\n+\nI\n","@x\nA\n+\nII\n","@x\nAC\n"}){
            var path=file(text);assertThrows(IOException.class,()->new FastqPreviewReader().read(path,null,()->{}));
            Files.delete(path);assertFalse(Files.exists(path));
        }
    }
    @Test public void gcUsesTheRootLocaleAndDoesNotInferSequenceType()throws Exception{
        var previous=Locale.getDefault();Locale.setDefault(Locale.GERMANY);
        try{var row=new FastaPreviewReader().read(file(">protein\nACGTWXYZ\n"),null,()->{}).rows().getFirst();
            assertEquals("25.00",row.values().get(3));assertTrue(row.warnings().isEmpty());
        }finally{Locale.setDefault(previous);}
    }
    @Test public void strictUtf8AndNulChecksRemainActiveBeyondDisplayedSequenceText()throws Exception{
        var path=files.newFile().toPath();byte[] data=(">seq\n"+"A".repeat(6000)+"\n").getBytes(StandardCharsets.UTF_8);
        data[data.length-2]=(byte)0xff;Files.write(path,data);
        assertThrows(IOException.class,()->new FastaPreviewReader().read(path,null,()->{}));
        data[data.length-2]=0;Files.write(path,data);assertThrows(IOException.class,()->new FastaPreviewReader().read(path,null,()->{}));
    }
    @Test public void cancelledFullRecordReadsReleaseTheirChannel()throws Exception{
        var path=file(">seq\n"+"ACGT".repeat(100000)+"\n");var calls=new AtomicInteger();
        assertThrows(CancellationException.class,()->new FastaPreviewReader().read(path,null,()->{if(calls.incrementAndGet()>12)throw new CancellationException();}));
        Files.delete(path);assertFalse(Files.exists(path));
    }
    @Test public void fastaStreamsRecordsBeyond64MiBInPlainGzipAndBgzfWithBoundedHeap()throws Exception{
        byte[] line=("ACGT".repeat(8192)+"\n").getBytes(StandardCharsets.US_ASCII);
        var plain=files.newFile("large.fa").toPath();
        try(var out=Files.newOutputStream(plain)){
            out.write(">seq\n".getBytes(StandardCharsets.US_ASCII));
            for(int n=0;n<2049;n++)out.write(line);
            out.write(">next\nG\n".getBytes(StandardCharsets.US_ASCII));
        }
        var gzip=files.newFile("large.fa.gz").toPath();
        try(var source=Files.newInputStream(plain);var out=new GZIPOutputStream(Files.newOutputStream(gzip),65536)){source.transferTo(out);}
        var bgzf=files.newFile("large.fa.bgz").toPath();
        try(var source=Files.newInputStream(plain);var out=Files.newOutputStream(bgzf)){
            byte[] block=new byte[32768];int count;
            while((count=source.readNBytes(block,0,block.length))>0)out.write(CompressedPreviewFixtures.block(java.util.Arrays.copyOf(block,count),false));
            out.write(CompressedPreviewFixtures.block(new byte[0],false));
        }
        for(var path:java.util.List.of(plain,gzip,bgzf)){
            long size=Files.size(path);var page=new FastaPreviewReader().read(path,null,()->{});
            assertEquals(1,page.rows().size());assertEquals(Long.toString(2049L*32768),page.rows().getFirst().values().get(2));
            assertEquals("50.00",page.rows().getFirst().values().get(3));assertEquals(4096,page.rows().getFirst().values().get(4).length());
            assertTrue(page.rows().getFirst().warnings().toString().contains("complete streamed record"));
            assertNotNull(page.next());assertTrue(page.warnings().toString().contains("scan budget"));
            var next=new FastaPreviewReader().read(path,page.next(),()->{});
            assertEquals(5L+2049L*line.length,next.rows().getFirst().offset());assertEquals("100.00",next.rows().getFirst().values().get(3));
            assertEquals(size,Files.size(path));
        }
    }
    @Test public void fastqChecksFullMatchingLengthsBeyond64MiBCombinedInput()throws Exception{
        byte[] sequence=("ACGT".repeat(8192)+"\n").getBytes(StandardCharsets.US_ASCII);
        byte[] quality=("I".repeat(32768)+"\n").getBytes(StandardCharsets.US_ASCII);
        var path=files.newFile("large.fq").toPath();
        try(var out=Files.newOutputStream(path)){
            out.write("@seq\n".getBytes(StandardCharsets.US_ASCII));for(int n=0;n<1025;n++)out.write(sequence);
            out.write("+seq\n".getBytes(StandardCharsets.US_ASCII));for(int n=0;n<1025;n++)out.write(quality);
            out.write("@next\nA\n+\nI\n".getBytes(StandardCharsets.US_ASCII));
        }
        var page=new FastqPreviewReader().read(path,null,()->{});
        assertEquals(1,page.rows().size());assertEquals(Long.toString(1025L*32768),page.rows().getFirst().values().get(2));
        assertEquals(4096,page.rows().getFirst().values().get(3).length());assertEquals(4096,page.rows().getFirst().values().get(4).length());
        var next=new FastqPreviewReader().read(path,page.next(),()->{});
        assertEquals("next",next.rows().getFirst().values().getFirst());
        assertTrue(page.rows().getFirst().warnings().toString().contains("full lengths were checked"));
    }
}
