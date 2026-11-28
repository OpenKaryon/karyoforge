package org.openkaryon.karyoforge.biology.genome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.zip.GZIPOutputStream;
import static org.junit.Assert.*;

public final class TabixChunksTest {
    @Rule public TemporaryFolder files=new TemporaryFolder();
    private static final GenomeRegion LOCUS=new GenomeRegion("chr1",1,10);
    static final class Index extends DataOutputStream {
        final ByteArrayOutputStream bytes;
        Index(){this(new ByteArrayOutputStream());}
        private Index(ByteArrayOutputStream bytes){super(bytes);this.bytes=bytes;}
        Index i(int value)throws IOException{writeInt(Integer.reverseBytes(value));return this;}
        Index n(long value)throws IOException{writeLong(Long.reverseBytes(value));return this;}
        byte[] value(){return bytes.toByteArray();}
    }
    static Index header(boolean csi,String... names)throws Exception{
        var index=new Index();var data=String.join("\u0000",names).concat(names.length==0?"":"\u0000").getBytes(StandardCharsets.UTF_8);
        index.write(csi?new byte[]{'C','S','I',1}:new byte[]{'T','B','I',1});
        if(csi)index.i(14).i(5).i(28+data.length);else index.i(names.length);
        index.i(2).i(1).i(2).i(0).i('#').i(0).i(data.length);index.write(data);if(csi)index.i(names.length);return index;
    }
    static void bin(Index index,boolean csi,int bin,long... pairs)throws Exception{
        index.i(bin);if(csi)index.n(0);index.i(pairs.length/2);for(long value:pairs)index.n(value);
    }
    private Path file(byte[] index,boolean gzip)throws Exception{
        var path=files.newFile().toPath();
        if(gzip)try(var output=new GZIPOutputStream(Files.newOutputStream(path))){output.write(index);}
        else Files.write(path,index);return path;
    }
    private TabixChunks.Selection query(byte[] index,boolean gzip)throws Exception{return TabixChunks.read(file(index,gzip),LOCUS,()->{});}
    @Test public void tbiAndCsiMergeOverlappingAdjacentAndOrderedChunksFromTheSelectedContig()throws Exception{
        for(boolean csi:new boolean[]{false,true})for(boolean gzip:new boolean[]{false,true}){
            var index=header(csi,"other","chr1");index.i(1);bin(index,csi,0,10,20);if(!csi)index.i(2).n(0).n(0);
            index.i(2);bin(index,csi,4682,9999,10000);bin(index,csi,0,500,600,150,250,100,200,250,300);if(!csi)index.i(0);
            var selected=query(index.value(),gzip);
            assertEquals(List.of(new TabixChunks.Chunk(100,300),new TabixChunks.Chunk(500,600)),selected.chunks());
            assertEquals(csi?"CSI":"TBI",selected.kind());assertTrue(selected.rawBytes()>0);assertTrue(selected.decodedBytes()>0);
        }
    }
    @Test public void missingContigAndLociBeyondTbiCoverageReturnNoChunks()throws Exception{
        var index=header(false,"other");index.i(0).i(0);assertTrue(query(index.value(),false).chunks().isEmpty());
        index=header(false,"chr1");index.i(1);bin(index,false,0,1,2);index.i(0);
        var path=file(index.value(),false);
        assertTrue(TabixChunks.read(path,new GenomeRegion("chr1",700_000_000,700_000_001),()->{}).chunks().isEmpty());
    }
    @Test public void magicTruncationInvalidCountsAndCsiGeometryFailBeforeLargeAllocation()throws Exception{
        assertThrows(IOException.class,()->query(new byte[]{1,2,3,4},false));
        var shortHeader=header(false,"chr1").value();assertThrows(IOException.class,()->query(shortHeader,false));
        for(int count:new int[]{-1,100_001}){
            var index=new Index();index.write(new byte[]{'T','B','I',1});index.i(count).i(2).i(1).i(2).i(0).i('#').i(0).i(0);
            assertThrows(IOException.class,()->query(index.value(),false));
        }
        for(int[] geometry:new int[][]{{-1,5,28},{31,5,28},{14,11,28},{30,10,28},{14,5,27},{14,5,1_048_577}}){
            var index=new Index();index.write(new byte[]{'C','S','I',1});for(int value:geometry)index.i(value);
            assertThrows(IOException.class,()->query(index.value(),false));
        }
    }
    @Test public void namesRequireStrictUtf8TerminationAndConsistentUniqueSelectedContigs()throws Exception{
        var duplicate=header(false,"chr1","chr1");assertThrows(IOException.class,()->query(duplicate.value(),false));
        var empty=header(false,"");assertThrows(IOException.class,()->query(empty.value(),false));
        var invalid=header(false,"chr1").value();invalid[invalid.length-2]=(byte)255;assertThrows(IOException.class,()->query(invalid,false));
        var unterminated=header(false,"chr1").value();unterminated[unterminated.length-1]='x';assertThrows(IOException.class,()->query(unterminated,false));
    }
    @Test public void selectedChunksRejectReversedAndUnsupportedOffsetsAndIgnoreEmptyRanges()throws Exception{
        for(long[] pair:new long[][]{{20,10},{Long.MIN_VALUE,1},{1,Long.MIN_VALUE}}){
            var index=header(false,"chr1");index.i(1);bin(index,false,0,pair);index.i(0);
            assertThrows(IOException.class,()->query(index.value(),false));
        }
        var index=header(false,"chr1");index.i(1);bin(index,false,0,0,0,10,10);index.i(0);assertTrue(query(index.value(),false).chunks().isEmpty());
    }
    @Test public void excessiveSelectedChunksAndLinearIntervalsHaveExplicitBudgets()throws Exception{
        var index=header(false,"chr1");index.i(1).i(0).i(TabixChunks.MAX_CHUNKS+1);
        for(int chunk=0;chunk<=TabixChunks.MAX_CHUNKS;chunk++)index.n(chunk*2L).n(chunk*2L+1);
        var value=index.value();assertTrue(assertThrows(IOException.class,()->query(value,false)).getMessage().contains("16,384"));
        var intervals=header(false,"chr1");intervals.i(0).i(8_000_000);
        assertTrue(assertThrows(IOException.class,()->query(intervals.value(),false)).getMessage().contains("linear"));
    }
    @Test public void oversizedSparseRawIndexIsRejectedBeforeReadingItsBody()throws Exception{
        var path=files.newFile().toPath();try(var data=new java.io.RandomAccessFile(path.toFile(),"rw")){data.setLength(TabixChunks.MAX_INDEX_BYTES+1);}
        assertTrue(assertThrows(IOException.class,()->TabixChunks.read(path,LOCUS,()->{})).getMessage().contains("64 MiB"));
    }
    @Test public void cancellationAndIndexIdentityChangesCannotReturnChunks()throws Exception{
        var index=header(false,"chr1");index.i(0).i(0);var path=file(index.value(),false);
        assertThrows(CancellationException.class,()->TabixChunks.read(path,LOCUS,()->{throw new CancellationException();}));
        var before=Files.getLastModifiedTime(path);var checks=new java.util.concurrent.atomic.AtomicInteger();
        assertTrue(assertThrows(IOException.class,()->TabixChunks.read(path,LOCUS,()->{
            if(checks.incrementAndGet()==2)try{Files.setLastModifiedTime(path,FileTime.fromMillis(before.toMillis()+10_000));}
            catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
        })).getMessage().contains("changed during"));
    }
    @Test public void compressedIndexCannotExpandBeyondItsDecodeBudget()throws Exception{
        var path=files.newFile().toPath();
        try(var output=new GZIPOutputStream(Files.newOutputStream(path))){
            var index=header(false,"chr1");index.i(5);output.write(index.value());var zeroes=new byte[64*1024];
            for(int bin=0;bin<5;bin++){
                var metadata=new Index();metadata.i(4682).i(1_000_000);output.write(metadata.value());
                int left=16_000_000;while(left>0){int count=Math.min(left,zeroes.length);output.write(zeroes,0,count);left-=count;}
            }
        }
        assertTrue(assertThrows(IOException.class,()->TabixChunks.read(path,LOCUS,()->{})).getMessage().contains("budget"));
    }
}
