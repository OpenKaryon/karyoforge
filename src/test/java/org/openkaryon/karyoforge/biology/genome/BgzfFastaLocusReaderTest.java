package org.openkaryon.karyoforge.biology.genome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openkaryon.karyoforge.data.preview.IndexedBgzfInput;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.concurrent.CancellationException;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;
import static org.junit.Assert.*;

public final class BgzfFastaLocusReaderTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    static byte[] block(byte[] text) {
        var deflater=new Deflater(6,true);byte[] encoded=new byte[65_536];int length;
        try{deflater.setInput(text);deflater.finish();length=deflater.deflate(encoded);assertTrue(deflater.finished());}
        finally{deflater.end();}
        var result=ByteBuffer.allocate(18+length+8).order(ByteOrder.LITTLE_ENDIAN);
        result.put(new byte[]{31,(byte)139,8,4,0,0,0,0,0,(byte)255,6,0,66,67,2,0});
        result.putShort((short)(result.capacity()-1));result.put(encoded,0,length);
        var crc=new CRC32();crc.update(text);result.putInt((int)crc.getValue());result.putInt(text.length);return result.array();
    }
    private void indexes(Path source,String fai,byte[] gzi) throws Exception {
        var stamp=Files.getLastModifiedTime(source);
        var f=Path.of(source+".fai");Files.writeString(f,fai);Files.setLastModifiedTime(f,stamp);
        var g=Path.of(source+".gzi");Files.write(g,gzi);Files.setLastModifiedTime(g,stamp);
    }
    private Path fixture(String newline) throws Exception {
        var source=files.newFile("data-"+files.getRoot().list().length+".fa.bgz").toPath();
        String sequence="acgt".repeat(25_000);var text=new StringBuilder(">chr1"+newline);
        for(int start=0;start<sequence.length();start+=57)text.append(sequence,start,Math.min(sequence.length(),start+57)).append(newline);
        byte[] decoded=text.toString().getBytes(StandardCharsets.US_ASCII);var compressed=new ByteArrayOutputStream();var offsets=new ArrayList<long[]>();
        for(int start=0;start<decoded.length;start+=37_000){
            if(start>0)offsets.add(new long[]{compressed.size(),start});
            compressed.write(block(java.util.Arrays.copyOfRange(decoded,start,Math.min(decoded.length,start+37_000))));
        }
        compressed.write(block(new byte[0]));Files.write(source,compressed.toByteArray());
        var gzi=ByteBuffer.allocate(8+16*offsets.size()).order(ByteOrder.LITTLE_ENDIAN).putLong(offsets.size());
        for(var row:offsets)gzi.putLong(row[0]).putLong(row[1]);
        indexes(source,"chr1\t100000\t"+(5+newline.length())+"\t57\t"+(57+newline.length())+"\n",gzi.array());return source;
    }
    private GenomeResult query(Path source,int start,int end) throws Exception {return new FastaLocusReader().query(source,new GenomeRegion("chr1",start,end),()->{});}
    @Test public void actualGziQueriesAcrossBlocksAndAllIndexedLineEndings() throws Exception {
        for(String newline:new String[]{"\n","\r\n","\r"}){
            var source=fixture(newline);var result=query(source,36_000,38_000);
            assertEquals("acgt".repeat(25_000).substring(35_999,38_000).toUpperCase(java.util.Locale.ROOT),result.items().getFirst().detail());
            assertTrue(result.access().contains("FAI/GZI"));assertTrue(result.dataBytes()>0&&result.dataBytes()<Files.size(source));
            assertEquals(Files.size(Path.of(source+".fai"))+Files.size(Path.of(source+".gzi")),result.indexBytes());
        }
    }
    @Test public void completeDecodedLocusKeepsOnlyABoundedSequencePrefix() throws Exception {
        var source=fixture("\n");var result=query(source,1,100_000);
        assertEquals("ACGT".repeat(1024),result.items().getFirst().detail());
        assertTrue(result.notes().getFirst().contains("100000"));assertTrue(result.dataBytes()<=Files.size(source));
    }
    @Test public void sparseFarBlockSkipsAnInvalidCompressedPrefix() throws Exception {
        var source=files.newFile("sparse.fa.gz").toPath();long physical=256L*1024*1024;
        var member=block("GTAC".repeat(500).getBytes(StandardCharsets.US_ASCII));
        try(var data=new java.io.RandomAccessFile(source.toFile(),"rw")){data.write(99);data.seek(physical);data.write(member);}
        var gzi=ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).putLong(1).putLong(physical).putLong(100_000).array();
        indexes(source,"chr1\t110000\t6\t110000\t110001\n",gzi);
        var result=query(source,99_995,100_010);
        assertEquals("GTAC".repeat(4),result.items().getFirst().detail());assertEquals(member.length,result.dataBytes());
    }
    @Test public void ordinaryGzipDoesNotFallBackToSequentialDecompression() throws Exception {
        var source=files.newFile("ordinary.fa.gz").toPath();
        try(var stream=new GZIPOutputStream(Files.newOutputStream(source))){stream.write(">chr1\nacgt\n".getBytes(StandardCharsets.US_ASCII));}
        indexes(source,"chr1\t4\t6\t4\t5\n",ByteBuffer.allocate(8).array());
        assertTrue(assertThrows(IOException.class,()->query(source,1,4)).getMessage().contains("BGZF"));
    }
    @Test public void missingStaleAndMutatedGziNeverPublishAResult() throws Exception {
        var source=fixture("\n");var index=Path.of(source+".gzi");byte[] retained=Files.readAllBytes(index);Files.delete(index);
        assertTrue(assertThrows(IOException.class,()->query(source,1,4)).getMessage().contains("existing .gzi"));
        Files.write(index,retained);var stamp=Files.getLastModifiedTime(source);
        Files.setLastModifiedTime(index,FileTime.fromMillis(stamp.toMillis()-10_000));
        assertTrue(assertThrows(IOException.class,()->query(source,1,4)).getMessage().contains("older than"));
        Files.setLastModifiedTime(index,stamp);var changed=new java.util.concurrent.atomic.AtomicBoolean();var checks=new java.util.concurrent.atomic.AtomicInteger();
        assertTrue(assertThrows(IOException.class,()->new FastaLocusReader().query(source,new GenomeRegion("chr1",1,4),()->{
            if(checks.incrementAndGet()==2)try{
                Files.setLastModifiedTime(index,FileTime.fromMillis(stamp.toMillis()+10_000));changed.set(true);
            }catch(IOException error){throw new java.io.UncheckedIOException(error);}
        })).getMessage().contains("changed during"));assertTrue(changed.get());
    }
    @Test public void corruptedSelectedBlockAndOutOfRangeGziFail() throws Exception {
        var source=fixture("\n");var bytes=Files.readAllBytes(source);bytes[bytes.length-28-8]^=1;Files.write(source,bytes);
        var stamp=Files.getLastModifiedTime(source);Files.setLastModifiedTime(Path.of(source+".fai"),stamp);Files.setLastModifiedTime(Path.of(source+".gzi"),stamp);
        assertThrows(IOException.class,()->query(source,95_000,100_000));
        var stable=fixture("\n");
        var gzi=ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).putLong(1).putLong(Files.size(stable)).putLong(37_000).array();
        Files.write(Path.of(stable+".gzi"),gzi);Files.setLastModifiedTime(Path.of(stable+".gzi"),Files.getLastModifiedTime(stable));
        assertThrows(IOException.class,()->query(stable,40_000,40_010));
    }
    @Test public void sharedBgzfDecoderEnforcesRawBudgetBeforeInflatingAnotherMember() throws Exception {
        var source=fixture("\n");
        assertTrue(assertThrows(IOException.class,()->{try(var stream=new IndexedBgzfInput(source,0,1,()->{})){stream.read();}}).getMessage().contains("read budget"));
        byte[] memberHeader=Files.readAllBytes(source);
        int firstMember=(memberHeader[16]&255)|((memberHeader[17]&255)<<8); firstMember++;
        try(var stream=new IndexedBgzfInput(source,0,firstMember+1,()->{})){
            assertThrows(IOException.class,()->stream.transferTo(java.io.OutputStream.nullOutputStream()));assertEquals(firstMember,stream.bytesRead());
        }
        assertThrows(CancellationException.class,()->{try(var stream=new IndexedBgzfInput(source,0,128*1024*1024,()->{throw new CancellationException();})){stream.read();}});
    }
    @Test public void ownedCurrentJavaWorkerUsesTheCompressedIndexSet() throws Exception {
        var source=fixture("\n");var result=GenomeProcess.query(source,new GenomeRegion("chr1",36_000,38_000),()->{});
        assertEquals(2001,result.items().getFirst().detail().length());assertTrue(result.access().contains("FAI/GZI"));assertEquals(0,GenomeProcess.activeChildren());
    }
}
