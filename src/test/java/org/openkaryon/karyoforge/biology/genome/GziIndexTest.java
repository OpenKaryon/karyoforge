package org.openkaryon.karyoforge.biology.genome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.CancellationException;
import static org.junit.Assert.*;

public final class GziIndexTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    private Path source() throws Exception { var path = files.newFile().toPath(); Files.write(path, new byte[1024]); return path; }
    private Path index(Path source, long count, long... pairs) throws Exception {
        var path = files.newFile().toPath(); var bytes = ByteBuffer.allocate(8 + 8 * pairs.length).order(ByteOrder.LITTLE_ENDIAN);
        bytes.putLong(count); for (long value : pairs) bytes.putLong(value); Files.write(path, bytes.array());
        Files.setLastModifiedTime(path, Files.getLastModifiedTime(source)); return path;
    }
    @Test public void implicitOriginAndFloorMappingsResolveExactVirtualOffsets() throws Exception {
        var source=source();var index=index(source,2,100,65_536,200,131_072);
        assertEquals(23,GziIndex.locate(source,index,23,()->{}).virtualOffset());
        assertEquals(100L<<16,GziIndex.locate(source,index,65_536,()->{}).virtualOffset());
        var located=GziIndex.locate(source,index,131_079,()->{});
        assertEquals((200L<<16)|7,located.virtualOffset());assertEquals(40,located.indexBytes());
    }
    @Test public void emptyIndexAndOptionalExplicitOriginAreBounded() throws Exception {
        var source=source();assertEquals(65_535,GziIndex.locate(source,index(source,0),65_535,()->{}).virtualOffset());
        assertEquals(9,GziIndex.locate(source,index(source,1,0,0),9,()->{}).virtualOffset());
        assertThrows(IOException.class,()->GziIndex.locate(source,index(source,0),65_536,()->{}));
    }
    @Test public void countLengthUnsignedAndTrailingBytesFailBeforeAllocation() throws Exception {
        var source=source();
        for(long count:new long[]{1,-1,Long.MAX_VALUE})assertThrows(IOException.class,()->GziIndex.locate(source,index(source,count),0,()->{}));
        var shortIndex=files.newFile().toPath();Files.write(shortIndex,new byte[7]);
        Files.setLastModifiedTime(shortIndex,Files.getLastModifiedTime(source));
        assertThrows(IOException.class,()->GziIndex.locate(source,shortIndex,0,()->{}));
        var trailing=index(source,0,9);assertThrows(IOException.class,()->GziIndex.locate(source,trailing,0,()->{}));
    }
    @Test public void duplicateDescendingAndOutOfSourceOffsetsFail() throws Exception {
        var source=source();
        for(long[] pairs:new long[][]{{100,65_536,100,131_072},{100,65_536,200,65_536},{100,65_536,90,131_072},{1024,1},{0,1},{1,-1},{-1,1},{0,0,0,0}}) {
            var index=index(source,pairs.length/2,pairs);
            assertThrows(IOException.class,()->GziIndex.locate(source,index,1,()->{}));
        }
    }
    @Test public void oversizedSparseIndexIsRejectedWithoutReadingItsPayload() throws Exception {
        var source=source();var index=files.newFile().toPath();
        try(var data=new java.io.RandomAccessFile(index.toFile(),"rw")){data.setLength(GziIndex.MAX_BYTES+8);}
        Files.setLastModifiedTime(index,Files.getLastModifiedTime(source));
        assertTrue(assertThrows(IOException.class,()->GziIndex.locate(source,index,0,()->{})).getMessage().contains("64 MiB"));
    }
    @Test public void fullStreamValidationIncludesRowsAfterTheSelectedBlock() throws Exception {
        var source=source();var index=index(source,3,100,65_536,200,131_072,150,196_608);
        assertThrows(IOException.class,()->GziIndex.locate(source,index,1,()->{}));
    }
    @Test public void staleChangedAndCancelledIndexesFailWithoutADataRead() throws Exception {
        var source=source();var index=index(source,1,100,65_536);
        var original=Files.getLastModifiedTime(source);
        Files.setLastModifiedTime(index,FileTime.fromMillis(original.toMillis()-10_000));
        assertTrue(assertThrows(IOException.class,()->GziIndex.locate(source,index,1,()->{})).getMessage().contains("older than"));
        Files.setLastModifiedTime(index,original);
        assertThrows(CancellationException.class,()->GziIndex.locate(source,index,1,()->{throw new CancellationException();}));
        var checks=new java.util.concurrent.atomic.AtomicInteger();
        assertTrue(assertThrows(IOException.class,()->GziIndex.locate(source,index,1,()->{
            if(checks.incrementAndGet()==3)try{Files.setLastModifiedTime(index,FileTime.fromMillis(original.toMillis()+10_000));}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
        })).getMessage().contains("changed during"));
    }
    @Test public void largePairStreamCrossesBufferBoundariesWithoutRetainingRows() throws Exception {
        var source=files.newFile().toPath();try(var data=new java.io.RandomAccessFile(source.toFile(),"rw")){data.setLength(200_000);}
        int rows=10_000;var pairs=new long[rows*2];for(int i=0;i<rows;i++){pairs[2*i]=(i+1)*10L;pairs[2*i+1]=(i+1)*60_000L;}
        var index=index(source,rows,pairs);var result=GziIndex.locate(source,index,600_000_007L,()->{});
        assertEquals((100_000L<<16)|7,result.virtualOffset());assertEquals(160_008,result.indexBytes());
    }
}
