package org.openkaryon.karyoforge.biology.genome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.zip.GZIPOutputStream;
import static org.junit.Assert.*;

public final class BinaryCsiTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private static final GenomeRegion LOCUS=new GenomeRegion("chr1",1,10);
    private static TabixChunksTest.Index header(int shift,int depth,int auxiliary,int references) throws Exception {
        var index=new TabixChunksTest.Index();index.write(new byte[]{'C','S','I',1});index.i(shift).i(depth).i(auxiliary);if(auxiliary>=0&&auxiliary<=1024)index.write(new byte[auxiliary]);index.i(references);return index;
    }
    private Path file(byte[] bytes,boolean gzip) throws Exception {
        Path file=temp.newFile().toPath();if(gzip)try(var out=new GZIPOutputStream(Files.newOutputStream(file))){out.write(bytes);}else Files.write(file,bytes);return file;
    }
    private TabixChunks.Selection read(byte[] bytes,int reference,boolean gzip) throws Exception {return TabixChunks.readBinaryCsi(file(bytes,gzip),reference,LOCUS,()->{});}
    @Test public void rawAndCompressedIndexesNeedNoTextAuxiliaryNamesAndMergeOnlySelectedChunks() throws Exception {
        for(boolean gzip:List.of(false,true))for(int auxiliary:List.of(0,4)) {
            var index=header(14,5,auxiliary,2).i(1);TabixChunksTest.bin(index,true,0,1,2);index.i(2);TabixChunksTest.bin(index,true,4682,900,1000);TabixChunksTest.bin(index,true,0,300,400,100,250,200,300);
            var selected=read(index.value(),1,gzip);assertEquals(List.of(new TabixChunks.Chunk(100,400)),selected.chunks());assertTrue(selected.rawBytes()>0);assertTrue(selected.decodedBytes()>0);
        }
    }
    @Test public void malformedGeometryReferencesOffsetsAndTruncatedMetadataAreRejected() throws Exception {
        for(int[] geometry:new int[][]{{-1,5,0,1},{31,5,0,1},{14,11,0,1},{14,5,-1,1},{14,5,1048577,1},{14,5,0,-1},{14,5,0,100001}}) {
            var index=header(geometry[0],geometry[1],geometry[2],geometry[3]);assertThrows(IOException.class,()->read(index.value(),0,false));
        }
        assertThrows(IOException.class,()->read(header(14,5,0,1).value(),1,false));assertThrows(IOException.class,()->read(new byte[]{1,2,3,4},0,false));
        for(long[] pair:new long[][]{{2,1},{Long.MIN_VALUE,1},{1,Long.MIN_VALUE}}) {var index=header(14,5,0,1).i(1);TabixChunksTest.bin(index,true,0,pair);assertThrows(IOException.class,()->read(index.value(),0,false));}
        assertThrows(IOException.class,()->read(header(14,5,0,1).i(1).i(0).n(0).i(1).n(10).value(),0,false));
    }
    @Test public void selectedChunkCountAndRawAndDecodedIndexBudgetsAreBounded() throws Exception {
        var index=header(14,5,0,1).i(1).i(0).n(0).i(TabixChunks.MAX_CHUNKS+1);for(int i=0;i<=TabixChunks.MAX_CHUNKS;i++)index.n(i*2L).n(i*2L+1);
        assertTrue(assertThrows(IOException.class,()->read(index.value(),0,false)).getMessage().contains("16,384"));
        Path oversized=temp.newFile().toPath();try(var data=new java.io.RandomAccessFile(oversized.toFile(),"rw")){data.setLength(TabixChunks.MAX_INDEX_BYTES+1);}
        assertTrue(assertThrows(IOException.class,()->TabixChunks.readBinaryCsi(oversized,0,LOCUS,()->{})).getMessage().contains("64 MiB"));
        Path expanded=temp.newFile().toPath();try(var out=new GZIPOutputStream(Files.newOutputStream(expanded))) {
            out.write(header(14,5,0,1).i(5).value());byte[] zeros=new byte[64000];
            for(int bin=0;bin<5;bin++){var metadata=new TabixChunksTest.Index().i(4682).n(0).i(1000000);out.write(metadata.value());for(int block=0;block<250;block++)out.write(zeros);}
        }
        assertTrue(assertThrows(IOException.class,()->TabixChunks.readBinaryCsi(expanded,0,LOCUS,()->{})).getMessage().contains("budget"));
    }
    @Test public void cancellationAndChangedIndexIdentityCannotReturnChunks() throws Exception {
        Path path=file(header(14,5,0,1).i(0).value(),false);assertThrows(CancellationException.class,()->TabixChunks.readBinaryCsi(path,0,LOCUS,()->{throw new CancellationException();}));
        var count=new java.util.concurrent.atomic.AtomicInteger();var stamp=Files.getLastModifiedTime(path);
        assertTrue(assertThrows(IOException.class,()->TabixChunks.readBinaryCsi(path,0,LOCUS,()->{if(count.incrementAndGet()==2)try{Files.setLastModifiedTime(path,FileTime.fromMillis(stamp.toMillis()+5000));}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}})).getMessage().contains("changed"));
    }
}
