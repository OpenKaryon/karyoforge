package org.openkaryon.karyoforge.biology.genome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.concurrent.CancellationException;
import static org.junit.Assert.*;

public final class PlainVcfLocusReaderTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static byte[] resource(String name) throws IOException {try(var in=PlainVcfLocusReaderTest.class.getResourceAsStream("/genome/idx/"+name)){if(in==null)throw new IOException(name);return in.readAllBytes();}}
    Path fixture(String kind,boolean alternate)throws Exception {
        Path dir=temp.newFolder().toPath(),source=dir.resolve("owned variant source.vcf");Files.write(source,resource(kind+".vcf"));
        Path index=alternate?dir.resolve("owned variant source.idx"):Path.of(source+".idx");Files.write(index,resource(kind+".vcf.idx"));Files.setLastModifiedTime(index,Files.getLastModifiedTime(source));return source;
    }
    private GenomeResult query(Path source) throws Exception {return GenomeProcess.query(source,TribbleChunksTest.REGION,()->{});}
    private Path rows(byte[] rows)throws Exception {
        Path source=temp.newFolder().toPath().resolve("rows.vcf");Files.write(source,rows);
        Files.write(Path.of(source+".idx"),TribbleChunksTest.linear(rows.length,0,rows.length).bytes());Files.setLastModifiedTime(Path.of(source+".idx"),Files.getLastModifiedTime(source));return source;
    }
    private Path rows(String rows)throws Exception {return rows(rows.getBytes(StandardCharsets.UTF_8));}
    @Test public void actualFactoryLinearAndIntervalIndexesMatchIndependentQueryAndRetainLiteralVcf() throws Exception {
        for(String kind:List.of("linear","interval"))for(boolean alternate:List.of(false,true)) {
            Path source=fixture(kind,alternate);byte[] original=Files.readAllBytes(source);var result=query(source);
            assertEquals(List.of("span","deletion"),result.items().stream().map(GenomeResult.Item::name).toList());assertEquals(20,result.items().getFirst().end());assertEquals(12,result.items().getLast().end());
            assertTrue(result.items().getFirst().detail().contains("END=20;NOTE=literal%3Bvalue\tGT\t0/1"));assertEquals("variant",result.items().getFirst().kind());
            assertEquals("VCF IDX "+kind+" indexed chunk query",result.access());assertTrue(result.dataBytes()>0);assertTrue(result.dataBytes()<Files.size(source));assertTrue(result.indexBytes()>0);assertFalse(result.limited());
            assertArrayEquals(original,Files.readAllBytes(source));assertEquals(0,GenomeProcess.activeChildren());
        }
    }
    @Test public void emptyQueriesDoNotScanSourceAndMissingIndexesAreNeverCreated() throws Exception {
        Path source=fixture("linear",false);assertTrue(GenomeProcess.query(source,new GenomeRegion("absent",1,10),()->{}).items().isEmpty());
        assertEquals(0,GenomeProcess.query(source,new GenomeRegion("chr1",150000,150010),()->{}).dataBytes());
        Files.delete(Path.of(source+".idx"));assertTrue(assertThrows(IOException.class,()->query(source)).getMessage().contains("existing .idx"));assertFalse(Files.exists(Path.of(source+".idx")));
    }
    @Test public void staleOversizedAndMalformedPreferredIndexesAreNotBypassedByAnAlias() throws Exception {
        Path source=fixture("interval",true),preferred=Path.of(source+".idx");Files.write(preferred,resource("linear.vcf.idx"));
        Files.setLastModifiedTime(preferred,FileTime.fromMillis(Files.getLastModifiedTime(source).toMillis()-5000));assertThrows(IOException.class,()->query(source));
        try(var out=java.nio.channels.FileChannel.open(preferred,java.nio.file.StandardOpenOption.WRITE)){out.position(TribbleChunks.MAX_INDEX_BYTES);out.write(java.nio.ByteBuffer.wrap(new byte[]{0}));}
        assertTrue(assertThrows(IOException.class,()->query(source)).getMessage().contains("64 MiB"));
        Files.write(preferred,new byte[]{1,2,3});Files.setLastModifiedTime(preferred,Files.getLastModifiedTime(source));assertThrows(IOException.class,()->query(source));assertTrue(Files.exists(source.resolveSibling("owned variant source.idx")));
    }
    @Test public void additionalOverlapAloneSetsRecordCapAndCompleteUtf8PrefixesRemainBounded() throws Exception {
        String row="chr1\t11\tvariant\tA\tC\t.\tPASS\t.\n";
        for(int count:List.of(2000,2001)) {var result=query(rows(row.repeat(count)));assertEquals(2000,result.items().size());assertEquals(count==2001,result.limited());}
        var item=query(rows("chr1\t11\t"+"é".repeat(400)+"\tAC\tA\t.\tPASS\tNOTE="+"界".repeat(12000)+"\r\n")).items().getFirst();
        assertTrue(item.name().getBytes(StandardCharsets.UTF_8).length<=256);assertTrue(item.detail().getBytes(StandardCharsets.UTF_8).length<=4096);assertFalse(item.detail().contains("�"));
    }
    @Test public void malformedUtf8NulCoordinatesAndLongRowsFailWithoutReturningPartialTracks() throws Exception {
        for(String text:List.of("chr1\tbad\tid\tA\tC\t.\tPASS\t.\n","chr1\t11\tid\tA\tC\t.\tPASS\tEND=10\n","chr1\t11\tid\tA\tC\t.\tPASS\tNUL=\0\n","chr1\t11\tid\tA\tC\t.\tPASS\tX="+"x".repeat(65_536)+"\n","chr1\t11\tid\n"))assertThrows(IOException.class,()->query(rows(text)));
        assertThrows(IOException.class,()->query(rows(new byte[]{(byte)255,'\n'})));
    }
    @Test public void disjointChunksSkipInvalidGapsAndMergeDuplicateIntervals() throws Exception {
        String first="chr1\t10\tone\tA\tC\t.\tPASS\t.\n",gap="INVALID UNSELECTED DATA\n",last="chr1\t11\ttwo\tA\tG\t.\tPASS\t.\n";
        Path source=rows(first+gap+last);long size=Files.size(source);var w=TribbleChunksTest.header(2,3,size,"").i(1).s("chr1").i(3);
        w.i(10).i(12).l(first.length()+gap.length()).i(last.length()).i(10).i(12).l(0).i(first.length()).i(10).i(12).l(0).i(first.length());
        Files.write(Path.of(source+".idx"),w.bytes());assertEquals(List.of("one","two"),query(source).items().stream().map(GenomeResult.Item::name).toList());
    }
    @Test public void chunkInsideRowIsRejectedButFinalSourceRowMayLackNewline() throws Exception {
        String row="chr1\t11\tid\tA\tC\t.\tPASS\t.";Path source=rows(row);assertEquals(1,query(source).items().size());
        Files.writeString(source,row+"\n#tail\n");Files.write(Path.of(source+".idx"),TribbleChunksTest.linear(Files.size(source),0,row.length()).bytes());
        assertTrue(assertThrows(IOException.class,()->query(source)).getMessage().contains("inside a source row"));
    }
    @Test public void aChunkCannotStartInsideAnOtherwiseParsableRow() throws Exception {
        String row="prefixchr1\t11\tid\tA\tC\t.\tPASS\t.\n";Path source=rows(row);
        Files.write(Path.of(source+".idx"),TribbleChunksTest.linear(row.length(),6,row.length()).bytes());
        assertTrue(assertThrows(IOException.class,()->query(source)).getMessage().contains("starts inside"));
    }
    @Test public void aSparseMultiGigabyteSourceIsSoughtWithoutScanningItsPrefix() throws Exception {
        Path source=temp.newFolder().toPath().resolve("sparse.vcf");byte[] row="chr1\t11\tsought\tA\tC\t.\tPASS\t.\n".getBytes(StandardCharsets.UTF_8);long offset=8L*1024*1024*1024;
        try(var out=java.nio.channels.FileChannel.open(source,java.nio.file.StandardOpenOption.CREATE_NEW,java.nio.file.StandardOpenOption.WRITE,java.nio.file.StandardOpenOption.SPARSE)){out.position(offset-1);out.write(java.nio.ByteBuffer.wrap(new byte[]{'\n'}));out.write(java.nio.ByteBuffer.wrap(row));}
        Files.write(Path.of(source+".idx"),TribbleChunksTest.linear(offset+row.length,offset,offset+row.length).bytes());var result=query(source);assertEquals("sought",result.items().getFirst().name());assertEquals(row.length+1,result.dataBytes());
    }
    @Test public void changedSourceOrIndexAndCancellationPreventPublication() throws Exception {
        for(boolean changeSource:List.of(false,true)) {
            Path source=fixture("linear",false),target=changeSource?source:Path.of(source+".idx");var checks=new java.util.concurrent.atomic.AtomicInteger();var stamp=Files.getLastModifiedTime(target);
            assertTrue(assertThrows(IOException.class,()->new PlainVcfLocusReader().query(source,TribbleChunksTest.REGION,()->{
                if(checks.incrementAndGet()==4)try{Files.setLastModifiedTime(target,FileTime.fromMillis(stamp.toMillis()+5000));}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
            })).getMessage().contains("changed"));
        }
        Path source=fixture("linear",false);assertThrows(CancellationException.class,()->GenomeProcess.query(source,TribbleChunksTest.REGION,()->{throw new CancellationException();}));assertEquals(0,GenomeProcess.activeChildren());
    }
}
