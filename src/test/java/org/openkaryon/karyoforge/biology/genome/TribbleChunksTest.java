package org.openkaryon.karyoforge.biology.genome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CancellationException;
import static org.junit.Assert.*;

public final class TribbleChunksTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    static final GenomeRegion REGION = new GenomeRegion("chr1", 10, 12);
    static final class W {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        W i(int value) { for (int n=0;n<4;n++) out.write(value >>> (n*8));return this; }
        W l(long value) { for (int n=0;n<8;n++) out.write((int)(value >>> (n*8)));return this; }
        W s(String value) { out.writeBytes(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));out.write(0);return this; }
        byte[] bytes() { return out.toByteArray(); }
    }
    static W header(int type, int version, long sourceSize, String embedded) {
        var w=new W().i(1480870228).i(type).i(version).s(embedded).l(sourceSize).l(0).s("").i(version<3?0x8000:0);
        if(version<3)w.i(1).s("chr1").i(1000);else w.i(1).s("portable").s("metadata");
        return w;
    }
    static W linear(long size, long... offsets) {
        var w=header(1,3,size,"https://example.invalid/ignored.vcf").i(1).s("chr1").i(10).i(offsets.length-1).i(0).i(0).i(1);
        for(long offset:offsets)w.l(offset);return w;
    }
    private Path write(byte[] value) throws Exception { Path p=temp.newFile().toPath();Files.write(p,value);return p; }
    private TribbleChunks.Selection read(W w) throws Exception { return TribbleChunks.read(write(w.bytes()),1000,REGION,()->{}); }
    @Test public void linearVersionsRetainOverlapsFromEarlierBinsWithoutResolvingEmbeddedPaths() throws Exception {
        for(int version:List.of(1,2,3)) {
            var w=header(1,version,1000,"arbitrary://unavailable/path?not-a-local-source").i(1).s("chr1").i(10).i(3).i(20).i(0).i(3).l(20).l(40).l(60).l(80);
            var result=read(w);assertEquals(List.of(new TribbleChunks.Chunk(20,60)),result.chunks());assertEquals("linear",result.kind());assertEquals(w.bytes().length,result.bytesRead());
        }
    }
    @Test public void intervalBlocksAreSortedAndMergedWithoutDuplicatingSourceRecords() throws Exception {
        var w=header(2,3,1000,"").i(1).s("chr1").i(4)
                .i(10).i(15).l(100).i(100).i(8).i(12).l(50).i(100).i(10).i(10).l(50).i(100).i(100).i(200).l(400).i(20);
        assertEquals(List.of(new TribbleChunks.Chunk(50,200)),read(w).chunks());
    }
    @Test public void absentContigsAndBeyondLastBinAreEmptyButStillValidateAllMetadata() throws Exception {
        Path p=write(linear(1000,10,20).bytes());assertTrue(TribbleChunks.read(p,1000,new GenomeRegion("missing",1,1),()->{}).chunks().isEmpty());
        assertTrue(TribbleChunks.read(p,1000,new GenomeRegion("chr1",100,120),()->{}).chunks().isEmpty());
        assertThrows(IOException.class,()->TribbleChunks.read(write(linear(1000,10,1001).bytes()),1000,new GenomeRegion("missing",1,1),()->{}));
    }
    @Test public void malformedMagicTypeVersionCountsGeometryOffsetsAndTruncationAreRejected() throws Exception {
        for(W w:List.of(new W().i(0),header(3,3,1000,"").i(0),header(1,4,1000,"").i(0),header(1,3,999,"").i(0),header(1,3,1000,"").i(-1),
                header(1,3,1000,"").i(1).s("chr1").i(0).i(1).i(0).i(0).i(1).l(10).l(20),linear(1000,20,10),linear(1000,-1,10),linear(1000,10,1001),
                header(2,3,1000,"").i(1).s("chr1").i(1).i(12).i(10).l(10).i(2),
                header(2,3,1000,"").i(1).s("chr1").i(1).i(10).i(12).l(999).i(Integer.MAX_VALUE)))
            assertThrows(IOException.class,()->read(w));
        byte[] complete=linear(1000,10,20).bytes();
        for(int length:new int[]{0,12,complete.length-1})assertThrows(IOException.class,()->TribbleChunks.read(write(java.util.Arrays.copyOf(complete,length)),1000,REGION,()->{}));
        assertThrows(IOException.class,()->read(linear(1000,10,20).i(0)));
    }
    @Test public void duplicateContigsOversizedStringsAndTruncatedCountTablesAreRejectedBeforeAllocation() throws Exception {
        var w=header(2,3,1000,"").i(2).s("chr1").i(0).s("chr1").i(0);assertThrows(IOException.class,()->read(w));
        assertThrows(IOException.class,()->read(header(1,3,1000,"x".repeat(65_537)).i(0)));
        assertThrows(IOException.class,()->read(header(1,3,1000,"").i(1).s("chr1").i(10).i(8_000_000).i(0).i(0).i(0)));
        assertThrows(IOException.class,()->read(header(2,3,1000,"").i(1).s("chr1").i(3_000_000)));
    }
    @Test public void selectedChunkLimitAndIndexFileLimitAreExplicitAndCancellationPropagates() throws Exception {
        var w=header(2,3,1000,"").i(1).s("chr1").i(16_385);
        for(int i=0;i<16_385;i++)w.i(10).i(12).l(10).i(2);
        assertTrue(assertThrows(IOException.class,()->read(w)).getMessage().contains("16,384"));
        Path index=write(new byte[0]);try(var out=java.nio.channels.FileChannel.open(index,java.nio.file.StandardOpenOption.WRITE)){out.position(TribbleChunks.MAX_INDEX_BYTES);out.write(java.nio.ByteBuffer.wrap(new byte[]{0}));}
        assertThrows(IOException.class,()->TribbleChunks.read(index,1000,REGION,()->{}));
        Path valid=write(linear(1000,10,20).bytes());assertThrows(CancellationException.class,()->TribbleChunks.read(valid,1000,REGION,()->{throw new CancellationException();}));
    }
}
