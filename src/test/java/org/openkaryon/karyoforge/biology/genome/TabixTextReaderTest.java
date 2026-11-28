package org.openkaryon.karyoforge.biology.genome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.CancellationException;
import static org.junit.Assert.*;

public final class TabixTextReaderTest {
    @Rule public TemporaryFolder files=new TemporaryFolder();
    private static final GenomeRegion REGION=new GenomeRegion("chr1",10,12);
    private Path source(byte[] decoded,boolean csi,long... chunks)throws Exception{
        var path=files.newFile("owned-"+files.getRoot().list().length+".bgz").toPath();var compressed=new ByteArrayOutputStream();
        for(int start=0;start<decoded.length;start+=4096)compressed.write(BgzfFastaLocusReaderTest.block(java.util.Arrays.copyOfRange(decoded,start,Math.min(decoded.length,start+4096))));
        long end=(long)compressed.size()<<16;compressed.write(BgzfFastaLocusReaderTest.block(new byte[0]));Files.write(path,compressed.toByteArray());
        var index=TabixChunksTest.header(csi,"chr1");index.i(1);TabixChunksTest.bin(index,csi,0,chunks.length==0?new long[]{0,end}:chunks);if(!csi)index.i(0);
        var target=Path.of(path+(csi?".csi":".tbi"));Files.write(target,index.value());Files.setLastModifiedTime(target,Files.getLastModifiedTime(path));return path;
    }
    private Path source(String text,boolean csi,long... chunks)throws Exception{return source(text.getBytes(StandardCharsets.UTF_8),csi,chunks);}
    private GenomeResult query(Path source,TabixTextReader.Format format)throws Exception{return new TabixTextReader().query(source,REGION,format,()->{});}
    @Test public void tbiAndCsiFilterBedOverlapsAndConvertOnlyItsStartCoordinate()throws Exception{
        for(boolean csi:new boolean[]{false,true}){
            var source=source("#header\nchr2\t0\t99\tunrelated\nchr1\t0\t10\tinterval\t0\t-\nchr1\t50\t60\tfar\n",csi);
            var result=query(source,TabixTextReader.Format.BED);assertEquals(1,result.items().size());var item=result.items().getFirst();
            assertEquals(1,item.start());assertEquals(10,item.end());assertEquals("interval",item.name());assertTrue(item.reverse());
            assertTrue(item.detail().startsWith("chr1\t0\t10"));assertTrue(result.access().contains(csi?"CSI":"TBI"));assertTrue(result.dataBytes()>0);assertTrue(result.indexBytes()>0);
        }
    }
    @Test public void vcfUsesRefSpanAndLiteralInfoEndOverride()throws Exception{
        var source=source("##fileformat=VCFv4.3\n#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\nchr1\t5\tlong\tA\t<DEL>\t.\tPASS\tEND=20\nchr1\t11\tdeletion\tAC\tA\t.\tPASS\t.\nchr1\t1\tfar\tA\tC\t.\tPASS\t.\n",false);
        var result=query(source,TabixTextReader.Format.VCF);assertEquals(2,result.items().size());
        assertEquals(20,result.items().get(0).end());assertEquals(12,result.items().get(1).end());assertEquals("variant",result.items().get(0).kind());
        assertTrue(result.items().getFirst().detail().contains("END=20"));
    }
    @Test public void gffAndGtfKeepLiteralAttributesAndOneBasedIntervals()throws Exception{
        var source=source("##gff-version 3\nchr1\tsynthetic\texon\t8\t12\t.\t-\t0\tgene_id \"literal<value>\";\n",true);
        var item=query(source,TabixTextReader.Format.ANNOTATION).items().getFirst();assertEquals(8,item.start());assertEquals(12,item.end());
        assertEquals("exon",item.name());assertTrue(item.reverse());assertTrue(item.detail().endsWith("gene_id \"literal<value>\";"));
    }
    @Test public void utf8RowsCrossBlocksAndRetainOnlyCompleteBoundedPrefixes()throws Exception{
        String name="é".repeat(400);String row="chr1\t11\t"+name+"\tA\tC\t.\tPASS\tLONG="+"界".repeat(10_000)+"\n";
        var result=query(source(row,false),TabixTextReader.Format.VCF);var item=result.items().getFirst();
        assertTrue(item.name().getBytes(StandardCharsets.UTF_8).length<=256);assertTrue(item.detail().getBytes(StandardCharsets.UTF_8).length<=4096);
        assertTrue(item.detail().contains("LONG="));assertTrue(result.dataBytes()>0);
    }
    @Test public void chunkSeeksSkipAnInvalidGapAndPreserveCumulativeRawReadCounts()throws Exception{
        String first="chr1\t9\t12\tfirst\n",gap="an invalid record outside selected chunks\n",last="chr1\t10\t20\tlast\n";
        int end=(first+gap+last).getBytes(StandardCharsets.UTF_8).length,start=(first+gap).getBytes(StandardCharsets.UTF_8).length;
        var source=source(first+gap+last,false,0,first.length(),start,end);var result=query(source,TabixTextReader.Format.BED);
        assertEquals(2,result.items().size());assertEquals("last",result.items().getLast().name());assertTrue(result.dataBytes()>Files.size(source));
    }
    @Test public void missingStaleAndChangedIndexesNeverCreateReplacementFiles()throws Exception{
        var source=source("chr1\t9\t12\titem\n",false);var index=Path.of(source+".tbi");byte[] saved=Files.readAllBytes(index);Files.delete(index);
        assertTrue(assertThrows(IOException.class,()->query(source,TabixTextReader.Format.BED)).getMessage().contains("existing .tbi"));assertFalse(Files.exists(index));
        Files.write(index,saved);var stamp=Files.getLastModifiedTime(source);Files.setLastModifiedTime(index,FileTime.fromMillis(stamp.toMillis()-10_000));
        assertTrue(assertThrows(IOException.class,()->query(source,TabixTextReader.Format.BED)).getMessage().contains("older than"));Files.setLastModifiedTime(index,stamp);
        var checks=new java.util.concurrent.atomic.AtomicInteger();
        assertTrue(assertThrows(IOException.class,()->new TabixTextReader().query(source,REGION,TabixTextReader.Format.BED,()->{
            if(checks.incrementAndGet()==3)try{Files.setLastModifiedTime(index,FileTime.fromMillis(stamp.toMillis()+10_000));}catch(IOException error){throw new java.io.UncheckedIOException(error);}
        })).getMessage().contains("changed during"));
    }
    @Test public void dataIdentityChangesAndCancellationCannotReturnTracks()throws Exception{
        var source=source("chr1\t9\t12\titem\n",false);var stamp=Files.getLastModifiedTime(source);var checks=new java.util.concurrent.atomic.AtomicInteger();
        assertTrue(assertThrows(IOException.class,()->new TabixTextReader().query(source,REGION,TabixTextReader.Format.BED,()->{
            if(checks.incrementAndGet()==2)try{Files.setLastModifiedTime(source,FileTime.fromMillis(stamp.toMillis()+10_000));}catch(IOException error){throw new java.io.UncheckedIOException(error);}
        })).getMessage().contains("changed during"));
        assertThrows(CancellationException.class,()->new TabixTextReader().query(source,REGION,TabixTextReader.Format.BED,()->{throw new CancellationException();}));
    }
    @Test public void malformedUtf8NulCoordinatesAndLongRowsFailWithoutPartialResults()throws Exception{
        for(String text:new String[]{"chr1\t9\n","chr1\tzero\t12\titem\n","chr1\t9\t8\tbad\n","chr1\t9\t12\tbad\0value\n","chr1\t9\t12\t"+"x".repeat(65_536)+"\n"}){
            var path=source(text,false);assertThrows(IOException.class,()->query(path,TabixTextReader.Format.BED));
        }
        byte[] text=("chr1\t9\t12\t"+"x".repeat(5000)+"\n").getBytes(StandardCharsets.UTF_8);text[text.length-2]=(byte)255;
        var path=source(text,false);assertThrows(IOException.class,()->query(path,TabixTextReader.Format.BED));
    }
    @Test public void itemLimitRequiresAnAdditionalOverlappingRecordAndEmptyBedIntervalsHaveNoBases()throws Exception{
        var rows=new StringBuilder("chr1\t10\t10\tempty\n");for(int index=0;index<2001;index++)rows.append("chr1\t9\t12\titem").append(index).append('\n');
        var result=query(source(rows.toString(),false),TabixTextReader.Format.BED);assertEquals(2000,result.items().size());assertTrue(result.limited());assertEquals("item1999",result.items().getLast().name());
        var exact=query(source("chr1\t9\t12\titem\n".repeat(2000),false),TabixTextReader.Format.BED);assertEquals(2000,exact.items().size());assertFalse(exact.limited());
    }
    @Test public void actualOwnedWorkerRoutesTheTextFormatAndItsExistingIndexSet()throws Exception {
        var original=source("chr1\t9\t12\tworker\n",false);
        var selected=original.resolveSibling("worker path with spaces.bed.bgz");
        Files.move(original,selected);Files.move(Path.of(original+".tbi"),Path.of(selected+".tbi"));
        var result=GenomeProcess.query(selected,REGION,()->{});
        assertEquals("worker",result.items().getFirst().name());assertTrue(result.access().contains("TBI"));
        assertEquals(0,GenomeProcess.activeChildren());assertEquals(java.util.List.of(Path.of(selected+".tbi")),GenomeFiles.indexes(selected));
        assertFalse(Files.exists(Path.of(selected+".fai")));assertFalse(Files.exists(Path.of(selected+".gzi")));
    }
    @Test public void alternateIndexNamesWorkAndPreferredStaleIndexesAreNotBypassed()throws Exception {
        var original=source("chr1\t9\t12\talternate\n",false);
        var selected=original.resolveSibling("alternate.bed.bgz");
        Files.move(original,selected);var appended=Path.of(selected+".tbi");Files.move(Path.of(original+".tbi"),appended);
        var alternate=selected.resolveSibling("alternate.bed.tbi");Files.move(appended,alternate);
        assertEquals(alternate,TabixTextReader.index(selected));
        var result=GenomeProcess.query(selected,REGION,()->{});assertEquals("alternate",result.items().getFirst().name());
        assertEquals(java.util.List.of(alternate),GenomeFiles.indexes(selected));
        Files.copy(alternate,appended);Files.setLastModifiedTime(appended,FileTime.fromMillis(Files.getLastModifiedTime(selected).toMillis()-10_000));
        assertTrue(assertThrows(IOException.class,()->query(selected,TabixTextReader.Format.BED)).getMessage().contains("older than"));
        assertEquals(0,GenomeProcess.activeChildren());
    }
}
