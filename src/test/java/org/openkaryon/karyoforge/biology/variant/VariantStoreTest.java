package org.openkaryon.karyoforge.biology.variant;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;
import static org.junit.Assert.*;

public final class VariantStoreTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    static final VariantStore.Limits LIMITS=new VariantStore.Limits(1024L*1024*1024,2*1024*1024,100000,1024*1024,2);
    static byte[] fixture() throws Exception {try(var input=VariantStoreTest.class.getResourceAsStream("/variant/annotated.vcf")){assertNotNull(input);return input.readAllBytes();}}
    static byte[] block(byte[] text) {
        var deflater=new Deflater(6,true);byte[] compressed=new byte[65536];int count;
        try {deflater.setInput(text);deflater.finish();count=deflater.deflate(compressed);assertTrue(deflater.finished());}finally{deflater.end();}
        var output=ByteBuffer.allocate(18+count+8).order(ByteOrder.LITTLE_ENDIAN);output.put(new byte[]{31,(byte)139,8,4,0,0,0,0,0,(byte)255,6,0,66,67,2,0});output.putShort((short)(output.capacity()-1));output.put(compressed,0,count);var crc=new CRC32();crc.update(text);output.putInt((int)crc.getValue());output.putInt(text.length);return output.array();
    }
    private Path source(String mode) throws Exception {
        Path path=temp.newFolder().toPath().resolve("source with spaces.vcf"+(mode.equals("plain")?"":".gz"));byte[] data=fixture();
        if(mode.equals("gzip"))try(var output=new GZIPOutputStream(Files.newOutputStream(path))){output.write(data);}
        else if(mode.equals("bgzf"))try(var output=Files.newOutputStream(path)){for(int offset=0;offset<data.length;offset+=71)output.write(block(java.util.Arrays.copyOfRange(data,offset,Math.min(data.length,offset+71))));output.write(block(new byte[0]));}
        else Files.write(path,data);return path;
    }
    private VariantStore open(Path source,Path root) throws Exception{return VariantStore.open(source,root,LIMITS,(fraction,rows)->{},()->{});}
    @Test public void plainGzipAndMultiMemberBgzfRetainExactRowsValuesAndBoundedColumns() throws Exception {
        for(String mode:List.of("plain","gzip","bgzf")) {
            Path source=source(mode),root=temp.newFolder().toPath();byte[] before=Files.readAllBytes(source);VariantCache.Handle handle;
            try(var store=open(source,root)) {
                assertEquals(4,store.rows());assertEquals(mode.equals("gzip"),store.decompressed());var schema=store.schema();assertEquals(46,schema.columns().size());
                var expected=new String(fixture(),StandardCharsets.UTF_8).lines().filter(line->!line.startsWith("#")).toList();for(int row=0;row<4;row++)assertEquals(expected.get(row),store.line(row,()->{}));
                assertEquals("GENE_B",store.value(0,schema.indexOf("SYMBOL"),()->{}));assertEquals("0.2",store.value(0,schema.indexOf("SpliceAI_max"),()->{}));assertEquals("p.Gly1=",store.value(0,schema.indexOf("HGVSp"),()->{}));assertEquals(0,store.present(schema.indexOf("INFO/gnomADe_AF")));
                var numbers=new ArrayList<Double>();store.numbers(schema.indexOf("gnomAD_max_AF"),(row,value)->numbers.add(value),()->{});assertEquals(.003,numbers.get(0),0);assertTrue(Double.isNaN(numbers.get(2)));
                var dictionary=store.dictionary(schema.indexOf("SYMBOL"));assertEquals(List.of("GENE_B","GENE_C","GENE_D","GENE_E"),dictionary);assertThrows(UnsupportedOperationException.class,()->dictionary.add("other"));var codes=new ArrayList<Integer>();store.codes(schema.indexOf("SYMBOL"),(row,code)->codes.add(code),()->{});assertEquals(List.of(0,1,2,3),codes);assertTrue(store.writtenBytes()>0);
                handle=store.detach();
            }
            VariantCacheTest.child("read",source.toString(),handle.directory().toString(),handle.token());
            try(var restored=VariantStore.reopen(source,handle,()->{})){assertEquals("0.968",restored.value(1,restored.schema().indexOf("PolyPhen_score"),()->{}));assertEquals("model-four",restored.value(3,restored.schema().indexOf("ID"),()->{}));}
            assertFalse(Files.exists(handle.directory()));assertArrayEquals(before,Files.readAllBytes(source));try(var files=Files.list(root)){assertEquals(0,files.count());}
        }
    }
    @Test public void aGlobalDictionaryBudgetFallsBackToCompleteSourceRowsWithoutLosingCells() throws Exception {
        Path source=source("plain"),root=temp.newFolder().toPath();var limits=new VariantStore.Limits(1024*1024,256,100000,1024,1);
        try(var store=VariantStore.open(source,root,limits,(fraction,rows)->{},()->{})) {
            int id=store.schema().indexOf("ID");assertFalse(store.indexed(id));assertNull(store.dictionary(id));assertEquals("model-one",store.value(0,id,()->{}));assertEquals("model-four",store.value(3,id,()->{}));assertThrows(IOException.class,()->store.codes(id,(row,code)->{},()->{}));
            var handle=store.detach();try(var restored=VariantStore.reopen(source,handle,()->{})){assertFalse(restored.indexed(id));assertEquals("model-two",restored.value(1,id,()->{}));}
        }
    }
    @Test public void lateValuesResolveEmptyInferredColumnsAndDiscardTheUnusedColumnFiles() throws Exception {
        for(boolean numeric:List.of(false,true)) {
            Path source=temp.newFolder().toPath().resolve("late.vcf"),root=temp.newFolder().toPath();String header="##fileformat=VCFv4.3\n##INFO=<ID=LATE,Number=.,Type=String>\n#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\n";
            try(var output=Files.newBufferedWriter(source)){output.write(header);for(int row=0;row<20000;row++)output.write("chr1\t1\t.\tA\tC\t.\t.\t.\n");output.write("chr1\t2\t.\tA\tC\t.\t.\tLATE="+(numeric?"7.5":"literal")+"\n");}
            VariantCache.Handle handle;
            try(var store=open(source,root)){int column=store.schema().indexOf("LATE");assertEquals(20001,store.rows());assertEquals(numeric?VariantSchema.Kind.NUMBER:VariantSchema.Kind.TEXT,store.schema().columns().get(column).kind());assertEquals(1,store.present(column));handle=store.detach();assertFalse(Files.exists(handle.directory().resolve(column+(numeric?".txt":".num"))));}
            try(var restored=VariantStore.reopen(source,handle,()->{})){assertEquals(numeric?"7.5":"literal",restored.value(20000,restored.schema().indexOf("LATE"),()->{}));}
        }
    }
    @Test public void cancellationDiskLimitsAndMalformedSourcesRemoveOnlyTheirOwnedPartialCaches() throws Exception {
        Path root=temp.newFolder().toPath(),unrelated=root.resolve("user-notes.txt");Files.writeString(unrelated,"retain");Path source=source("plain");var checks=new AtomicInteger();
        assertThrows(CancellationException.class,()->VariantStore.open(source,root,LIMITS,(fraction,rows)->{if(rows>=2)throw new CancellationException();},checks::incrementAndGet));assertTrue(checks.get()>0);
        assertThrows(IOException.class,()->VariantStore.open(source,root,new VariantStore.Limits(10,1024,100,1024,1),(fraction,rows)->{},()->{}));
        Files.writeString(source,"##fileformat=VCFv4.3\nchr1\t1\tmissing-header\n");assertThrows(IOException.class,()->open(source,root));
        try(var files=Files.list(root)){assertEquals(List.of(unrelated),files.toList());}assertEquals("retain",Files.readString(unrelated));
    }
    @Test public void malformedUtf8NulOversizedHeadersAndCorruptCompressionFailBeforePublication() throws Exception {
        Path root=temp.newFolder().toPath();
        for(byte[] bytes:List.of(new byte[]{(byte)255,10},"##fileformat=VCFv4.3\nNUL\0\n".getBytes(StandardCharsets.UTF_8),new byte[]{31,(byte)139,1,2,3})) {
            Path file=temp.newFile().toPath();Files.write(file,bytes);assertThrows(IOException.class,()->open(file,root));
        }
        Path compressed=source("bgzf");byte[] bytes=Files.readAllBytes(compressed);int size=(bytes[16]&255)+((bytes[17]&255)<<8)+1;bytes[size-8]^=1;Files.write(compressed,bytes);assertThrows(IOException.class,()->open(compressed,root));
        try(var files=Files.list(root)){assertEquals(0,files.count());}
    }
    @Test public void sourceIdentityChangesInvalidateNewOperationsAndAnImportCannotPublishChangedInputs() throws Exception {
        Path source=source("plain"),root=temp.newFolder().toPath();
        try(var store=open(source,root)) {
            Files.setLastModifiedTime(source,FileTime.fromMillis(Files.getLastModifiedTime(source).toMillis()+5000));assertThrows(IOException.class,()->store.row(0,()->{}));assertThrows(IOException.class,()->store.numbers(1,(row,value)->{},()->{}));
        }
        var changed=new java.util.concurrent.atomic.AtomicBoolean();assertThrows(IOException.class,()->VariantStore.open(source,root,LIMITS,(fraction,rows)->{if(changed.compareAndSet(false,true))try{Files.setLastModifiedTime(source,FileTime.fromMillis(Files.getLastModifiedTime(source).toMillis()+5000));}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}},()->{}));
        try(var files=Files.list(root)){assertEquals(0,files.count());}
    }
    @Test public void checksumChecksDetectColumnAndRowCursorCorruptionEvenWithPreservedTimestamps() throws Exception {
        Path source=source("plain"),root=temp.newFolder().toPath();var store=open(source,root);var handle=store.detach();
        try(var restored=VariantStore.reopen(source,handle,()->{})) {
            int column=restored.schema().indexOf("gnomAD_max_AF");Path numbers=handle.directory().resolve(column+".num");var stamp=Files.getLastModifiedTime(numbers);byte[] bytes=Files.readAllBytes(numbers);bytes[0]^=1;Files.write(numbers,bytes);Files.setLastModifiedTime(numbers,stamp);
            assertTrue(assertThrows(IOException.class,()->restored.numbers(column,(row,value)->{},()->{})).getMessage().contains("checksum"));
            Path offsets=handle.directory().resolve("offsets");stamp=Files.getLastModifiedTime(offsets);bytes=Files.readAllBytes(offsets);bytes[15]^=1;Files.write(offsets,bytes);Files.setLastModifiedTime(offsets,stamp);
            assertTrue(assertThrows(IOException.class,()->restored.line(0,()->{})).getMessage().contains("checksum"));
        }
    }
    @Test public void metadataAndDictionaryCorruptionFailWhenReopenedWithoutDeletingTheRetainedCache() throws Exception {
        for(String name:List.of("schema","dictionary")) {
            Path source=source("plain"),root=temp.newFolder().toPath();var store=open(source,root);int column=store.schema().indexOf("SYMBOL");var handle=store.detach();Path file=handle.directory().resolve(name.equals("schema")?"schema":column+".dict");byte[] bytes=Files.readAllBytes(file);bytes[bytes.length-1]^=1;Files.write(file,bytes);
            assertThrows(IOException.class,()->VariantStore.reopen(source,handle,()->{}));assertTrue(Files.exists(handle.directory()));try(var lease=VariantCache.acquire(handle)){lease.delete();}
        }
    }
    @Test public void cacheCannotBeReboundToAnotherSourceOrOpenedDuringAnActiveLease() throws Exception {
        Path source=source("plain"),other=source("plain"),root=temp.newFolder().toPath();var store=open(source,root);var handle=store.detach();
        assertThrows(IOException.class,()->VariantStore.reopen(other,handle,()->{}));try(var restored=VariantStore.reopen(source,handle,()->{})){assertThrows(IOException.class,()->VariantStore.reopen(source,handle,()->{}));assertThrows(IndexOutOfBoundsException.class,()->restored.line(4,()->{}));}
    }
    @Test public void aSourceChangeDuringSemanticParsingCannotReturnAnObsoleteRow() throws Exception {
        Path source=source("plain"),root=temp.newFolder().toPath();
        try(var store=open(source,root)) {
            var count=new AtomicInteger();store.row(0,count::incrementAndGet);int last=count.get();count.set(0);
            assertThrows(IOException.class,()->store.row(0,()->{if(count.incrementAndGet()==last)try{Files.setLastModifiedTime(source,FileTime.fromMillis(Files.getLastModifiedTime(source).toMillis()+5000));}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}}));
        }
    }
}
