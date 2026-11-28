package org.openkaryon.karyoforge.data.preview;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

/** Owned format fixtures; no external compression tool or user data is needed. */
public final class CompressedPreviewFixtures {
    private CompressedPreviewFixtures() {}
    public static byte[] gzip(byte[] source) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var stream = new GZIPOutputStream(out)) { stream.write(source); }
        return out.toByteArray();
    }
    public static byte[] bgzf(byte[] source, int chunk) throws IOException {
        if (chunk < 1 || chunk > 60 * 1024) throw new IllegalArgumentException();
        var out = new ByteArrayOutputStream();
        for (int start=0; start<source.length; start+=chunk) out.write(block(java.util.Arrays.copyOfRange(source,start,Math.min(source.length,start+chunk)),false));
        out.write(block(new byte[0],false));
        return out.toByteArray();
    }
    public static byte[] block(byte[] source, boolean extra) throws IOException {
        var packed = new ByteArrayOutputStream();
        var deflate = new Deflater(6,true);
        try {
            deflate.setInput(source); deflate.finish();
            byte[] buffer = new byte[4096];
            while (!deflate.finished()) { int n=deflate.deflate(buffer); packed.write(buffer,0,n); }
        } finally { deflate.end(); }
        int headerLength=extra?24:18;
        byte[] block=new byte[headerLength+packed.size()+8];
        block[0]=31; block[1]=(byte)139; block[2]=8; block[3]=4; block[9]=(byte)255;
        ushort(block,10,headerLength-12);
        int sub=12;
        if (extra) { block[12]='X'; block[13]='Y'; ushort(block,14,2); block[16]=42; block[17]=43; sub=18; }
        block[sub]='B'; block[sub+1]='C'; ushort(block,sub+2,2); ushort(block,sub+4,block.length-1);
        System.arraycopy(packed.toByteArray(),0,block,headerLength,packed.size());
        var crc=new CRC32(); crc.update(source); uint(block,block.length-8,crc.getValue()); uint(block,block.length-4,source.length);
        return block;
    }
    private static void ushort(byte[] data,int offset,int value) { data[offset]=(byte)value; data[offset+1]=(byte)(value>>>8); }
    private static void uint(byte[] data,int offset,long value) { for(int i=0;i<4;i++) data[offset+i]=(byte)(value>>>(8*i)); }
}
