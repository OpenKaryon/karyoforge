package org.openkaryon.karyoforge.data.preview;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;
import static org.junit.Assert.*;

public final class BgzfInputTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    private Path file(byte[] data) throws IOException { return Files.write(files.newFile().toPath(), data); }
    private static byte[] concat(byte[]... parts) throws IOException {
        var out=new ByteArrayOutputStream(); for(var part:parts) out.write(part); return out.toByteArray();
    }
    private static void ushort(byte[] data,int offset,int value) { data[offset]=(byte)value; data[offset+1]=(byte)(value>>>8); }
    private static void uint(byte[] data,int offset,long value) { for(int i=0;i<4;i++) data[offset+i]=(byte)(value>>>(8*i)); }
    private static byte[] member(byte[] text, boolean extra) throws IOException {
        var packed=new ByteArrayOutputStream();
        var deflate=new Deflater(6,true);
        try {
            deflate.setInput(text); deflate.finish();
            var buffer=new byte[4096];
            while(!deflate.finished()) { int n=deflate.deflate(buffer); packed.write(buffer,0,n); }
        } finally { deflate.end(); }
        int headerLength=extra?24:18;
        byte[] block=new byte[headerLength+packed.size()+8];
        block[0]=31;block[1]=(byte)139;block[2]=8;block[3]=4;block[9]=(byte)255;
        ushort(block,10,headerLength-12);
        int sub=12;
        if(extra){block[12]='X';block[13]='Y';ushort(block,14,2);block[16]=42;block[17]=43;sub=18;}
        block[sub]='B';block[sub+1]='C';ushort(block,sub+2,2);ushort(block,sub+4,block.length-1);
        System.arraycopy(packed.toByteArray(),0,block,headerLength,packed.size());
        var crc=new CRC32();crc.update(text);uint(block,block.length-8,crc.getValue());uint(block,block.length-4,text.length);
        return block;
    }
    private static byte[] block(String text) throws IOException { return member(text.getBytes(StandardCharsets.UTF_8),false); }

    @Test public void concatenatedMembersAndEmbeddedEmptyMarkersRemainReadable() throws Exception {
        var path=file(concat(block("alpha\n"),block(""),block("β\n"),block("")));
        assertTrue(BgzfInput.matches(path,()->{}));
        try(var input=new BgzfInput(path,0,()->{})){
            assertEquals("alpha\nβ\n",new String(input.readAllBytes(),StandardCharsets.UTF_8));
            assertEquals(Files.size(path)<<16,input.virtualOffset());
            assertEquals(-1,input.read());
        }
    }
    @Test public void virtualSeeksDoNotDecodeAnUnrelatedPrefix() throws Exception {
        byte[] badPrefix=block("broken prefix\n"),selected=block("wanted\nnext\n");
        badPrefix[badPrefix.length-8]^=1;
        var path=file(concat(badPrefix,selected,block("")));
        try(var input=new BgzfInput(path,((long)badPrefix.length<<16)|7,()->{})){
            assertEquals("next\n",new String(input.readAllBytes(),StandardCharsets.UTF_8));
            assertEquals(selected.length+28,input.bytesRead());
        }
        assertThrows(IOException.class,()->new BgzfInput(path,0,()->{}));
    }
    @Test public void virtualOffsetsTrackBytesWithinAndBetweenBlocks() throws Exception {
        byte[] first=block("ab"),second=block("cd");
        var path=file(concat(first,second,block("")));
        try(var input=new BgzfInput(path,0,()->{})){
            assertEquals(0,input.virtualOffset()); assertEquals('a',input.read()); assertEquals(1,input.virtualOffset());
            assertEquals('b',input.read()); assertEquals((long)first.length<<16,input.virtualOffset());
            assertEquals('c',input.read()); assertEquals(((long)first.length<<16)|1,input.virtualOffset());
            input.seek(1);assertEquals('b',input.read());
        }
    }
    @Test public void extraSubfieldsAndMaximumDecodedBlocksAreSupported() throws Exception {
        byte[] text=new byte[65536];Arrays.fill(text,(byte)'x');
        var path=file(concat(member(text,true),block("last"),block("")));
        assertTrue(BgzfInput.matches(path,()->{}));
        try(var input=new BgzfInput(path,0,()->{})){
            assertArrayEquals(concat(text,"last".getBytes(StandardCharsets.UTF_8)),input.readAllBytes());
        }
    }
    @Test public void oversizedDeclaredAndActualBlocksFailBeforeUnboundedAllocation() throws Exception {
        byte[] declared=block("line");uint(declared,declared.length-4,0xffffffffL);
        assertThrows(IOException.class,()->new BgzfInput(file(declared),0,()->{}));
        byte[] large=member(new byte[65537],false);
        // Hide the oversized expansion in a small, superficially legal footer.
        uint(large,large.length-4,1);
        var error=assertThrows(IOException.class,()->new BgzfInput(file(large),0,()->{}));
        assertTrue(error.getMessage(),error.getMessage().contains("exceeds 64 KiB"));
    }
    @Test public void crcSizeAndTruncationErrorsAreNotAcceptedAsText() throws Exception {
        byte[] original=block("original");
        for(int offset:new int[]{original.length-8,original.length-4}){
            byte[] bad=original.clone();bad[offset]^=1;
            assertThrows(IOException.class,()->new BgzfInput(file(bad),0,()->{}));
        }
        for(int length:new int[]{0,1,11,17,original.length-1}){
            var path=file(Arrays.copyOf(original,length));
            if(length==0){try(var input=new BgzfInput(path,0,()->{})){assertEquals(-1,input.read());}}
            else assertThrows(IOException.class,()->new BgzfInput(path,0,()->{}));
        }
    }
    @Test public void malformedExtraFieldsAndImpossibleMemberSizesFail() throws Exception {
        byte[] original=block("line");
        for(int[] change:new int[][]{{14,1},{16,0},{16,20},{10,255},{3,0}}){
            byte[] bad=original.clone();bad[change[0]]=(byte)change[1];
            assertThrows(IOException.class,()->new BgzfInput(file(bad),0,()->{}));
        }
    }
    @Test public void ordinaryGzipIsNotMislabelledAsBgzf() throws Exception {
        var packed=new ByteArrayOutputStream();
        try(var gzip=new GZIPOutputStream(packed)){gzip.write("plain gzip\n".getBytes(StandardCharsets.UTF_8));}
        assertFalse(BgzfInput.matches(file(packed.toByteArray()),()->{}));
        assertFalse(BgzfInput.matches(file("plain text".getBytes(StandardCharsets.UTF_8)),()->{}));
    }
    @Test public void invalidVirtualCursorsFailAndCancellationClosesOwnedChannels() throws Exception {
        var path=file(concat(block("short"),block("")));
        assertThrows(IOException.class,()->new BgzfInput(path,-1,()->{}));
        assertThrows(IOException.class,()->new BgzfInput(path,6,()->{}));
        assertThrows(IOException.class,()->new BgzfInput(path,((Files.size(path)+1)<<16),()->{}));
        var calls=new AtomicInteger();
        assertThrows(CancellationException.class,()->new BgzfInput(path,0,()->{if(calls.incrementAndGet()>2)throw new CancellationException();}));
        Files.delete(path);assertFalse(Files.exists(path));
    }
}
