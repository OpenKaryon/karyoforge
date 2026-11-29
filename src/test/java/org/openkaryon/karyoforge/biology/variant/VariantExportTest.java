package org.openkaryon.karyoforge.biology.variant;

import htsjdk.samtools.util.BlockCompressedOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import static org.junit.Assert.*;

public final class VariantExportTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    static final long BUDGET = 256L * 1024 * 1024;
    static final String HEADER = "##fileformat=VCFv4.3\n##INFO=<ID=T,Number=1,Type=String,Description=\"Complete text\">\n#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\n";
    static String row(int pos, String value) {return "chr1\t"+pos+"\t.\tA\tG\t.\tPASS\tT="+value+"\n";}
    VariantStore store(String text, int compression) throws Exception {
        Path source = temp.newFile().toPath();
        if (compression == 0) Files.writeString(source, text);
        else try (var output = compression == 1 ? new GZIPOutputStream(Files.newOutputStream(source)) : new BlockCompressedOutputStream(Files.newOutputStream(source),source,5,new htsjdk.samtools.util.zip.DeflaterFactory(){@Override public java.util.zip.Deflater makeDeflater(int level,boolean nowrap){return new java.util.zip.Deflater(level,nowrap);}})) {output.write(text.getBytes(StandardCharsets.UTF_8));}
        return VariantStore.open(source, temp.newFolder().toPath(), new VariantStore.Limits(BUDGET, 8192, 100, 65536, 2), (a,b)->{}, ()->{});
    }
    static String digest(Path path) throws Exception {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));}
    static void result(VariantExport.Result result, int rows, Path target) throws Exception {assertEquals(rows, result.rows());assertEquals(Files.size(target), result.bytes());assertEquals(digest(target), result.sha256());}
    @Test public void vcfPreservesRawHeaderRecordsAndEscapesFilterAcrossPlainGzipAndBgzfSources() throws Exception {
        String expression = "T != 'missing'\nand POS >= 2", first = row(1,"one"), second = row(2,"a%09b%0Ac_%25"), third = row(3,"𐐀☃");
        for (int compression = 0; compression < 3; compression++) try (var store = store((HEADER+"\n"+first+"\n"+second+third).replace("\n","\r\n"),compression);var selection = VariantFilter.select(expression,store,BUDGET,()->{})) {
            for (String extension : List.of(".vcf", ".vcf.gz")) {
                Path target = temp.getRoot().toPath().resolve("out-"+compression+extension);var exported = VariantExport.vcf(store,selection,target,BUDGET,()->{});result(exported,2,target);
                String actual;
                if (extension.endsWith(".gz")) {assertTrue(VariantSource.bgzf(target));try(var input = new GZIPInputStream(Files.newInputStream(target))) {actual = new String(input.readAllBytes(),StandardCharsets.UTF_8);}}
                else actual = Files.readString(target);
                assertEquals(HEADER.replace("#CHROM\t", "##KaryoForgeFilter=\"T != 'missing' and POS >= 2\"\n#CHROM\t")+second+third, actual);
                assertArrayEquals(new int[]{1,2}, selection.page(0,200,()->{}));
            }
        }
    }
    @Test public void metadataQuotesBackslashesAndCarriageReturnsStayInsideOneHeaderLine() throws Exception {
        String expression = "T != \"a\\\\b\\\"c\"\r\nand POS > 0";
        try(var store=store(HEADER+row(1,"value"),0);var selection=VariantFilter.select(expression,store,BUDGET,()->{})) {
            Path target=temp.newFile().toPath();VariantExport.vcf(store,selection,target,BUDGET,()->{});
            String expected="##KaryoForgeFilter=\""+expression.replace("\\","\\\\").replace("\"","\\\"").replace('\n',' ').replace('\r',' ')+"\"";
            assertTrue(Files.readAllLines(target).contains(expected));assertEquals(5,Files.readAllLines(target).size());
        }
    }
    @Test public void tsvUsesWholeSortedSelectionSelectedColumnOrderAndCompleteDecodedValues() throws Exception {
        String longText="prefix"+"x".repeat(12000)+"%09tab%0Aline";
        try(var store=store(HEADER+row(1,"beta")+row(2,longText)+row(3,"alpha"),0);var selection=VariantFilter.select("POS > 1",store,BUDGET,()->{});var order=VariantOrder.sort(store,selection.handle(),store.schema().indexOf("POS"),false,BUDGET,()->{})) {
            Path target=temp.newFile().toPath();int text=store.schema().indexOf("T"),position=store.schema().indexOf("POS");
            result(VariantExport.tsv(store,selection,order,new int[]{text,position},target,BUDGET,()->{}),2,target);
            assertEquals("T\tPOS\nalpha\t3\n"+"prefix"+"x".repeat(12000)+" tab line\t2\n",Files.readString(target));
            VariantExport.tsv(store,selection,null,new int[]{position,text},target,BUDGET,()->{});assertTrue(Files.readString(target).startsWith("POS\tT\n2\tprefix"));
            Path vcf=temp.newFile().toPath();VariantExport.vcf(store,selection,vcf,BUDGET,()->{});assertTrue(Files.readString(vcf).indexOf("chr1\t2\t")<Files.readString(vcf).indexOf("chr1\t3\t"));
        }
    }
    @Test public void emptyResultsHaveHeadersAndValidBgzfTermination() throws Exception {
        try(var store=store(HEADER+row(1,"."),0);var selection=VariantFilter.select("POS > 2",store,BUDGET,()->{})) {
            Path vcf=temp.getRoot().toPath().resolve("empty.vcf.gz"),tsv=temp.newFile().toPath();
            result(VariantExport.vcf(store,selection,vcf,BUDGET,()->{}),0,vcf);try(var input=new GZIPInputStream(Files.newInputStream(vcf))) {assertTrue(new String(input.readAllBytes(),StandardCharsets.UTF_8).endsWith("INFO\n"));}
            result(VariantExport.tsv(store,selection,null,new int[]{1,2},tsv,BUDGET,()->{}),0,tsv);assertEquals("POS\tID\n",Files.readString(tsv));
        }
    }
    @Test public void cancellationAndByteBudgetNeverReplacePriorTargetAndReclaimOnlyOwnedTemporary() throws Exception {
        try(var store=store(HEADER+row(1,"x".repeat(24000)),0);var selection=VariantFilter.select("",store,BUDGET,()->{})) {
            Path directory=temp.newFolder().toPath(),target=directory.resolve("output.vcf"),neighbor=directory.resolve(".karyoforge-export-neighbor.tmp");Files.writeString(target,"previous");Files.writeString(neighbor,"unrelated");
            assertThrows(IOException.class,()->VariantExport.vcf(store,selection,target,200,()->{}));assertEquals("previous",Files.readString(target));
            var calls=new AtomicInteger();assertThrows(CancellationException.class,()->VariantExport.vcf(store,selection,target,BUDGET,()->{if(calls.incrementAndGet()>=20)throw new CancellationException();}));assertTrue(calls.get()>=20);assertEquals("previous",Files.readString(target));
            try(var files=Files.list(directory)) {assertEquals(Set.of(target,neighbor),new HashSet<>(files.toList()));}assertEquals("unrelated",Files.readString(neighbor));
            assertArrayEquals(new int[]{0},selection.page(0,200,()->{}));
        }
    }
    @Test public void changedOriginalOrCacheCursorRejectsExportBeforePublication() throws Exception {
        try(var store=store(HEADER+row(1,"text"),0);var selection=VariantFilter.select("",store,BUDGET,()->{})) {
            Path target=temp.newFile().toPath();Files.writeString(target,"previous");Path cursors=store.operationHandle().directory().resolve("offsets");var modified=Files.getLastModifiedTime(cursors);byte[] content=Files.readAllBytes(cursors);content[15]^=1;Files.write(cursors,content);Files.setLastModifiedTime(cursors,modified);
            assertThrows(IOException.class,()->VariantExport.vcf(store,selection,target,BUDGET,()->{}));assertEquals("previous",Files.readString(target));
        }
        Path original=temp.newFile().toPath();Files.writeString(original,HEADER+row(1,"text"));
        try(var store=VariantStore.open(original,temp.newFolder().toPath(),(a,b)->{},()->{});var selection=VariantFilter.select("",store,BUDGET,()->{})) {
            Path directory=temp.newFolder().toPath(),target=directory.resolve("out.vcf");Files.writeString(target,"previous");var mutations=new AtomicInteger();
            assertThrows(IOException.class,()->VariantExport.vcf(store,selection,target,BUDGET,()->{
                try(var files=Files.list(directory)) {if(mutations.get()==0 && files.anyMatch(p->{try{return p.getFileName().toString().endsWith(".tmp")&&Files.size(p)>0;}catch(IOException e){throw new UncheckedIOException(e);}})) {Files.writeString(original,"\n",StandardOpenOption.APPEND);mutations.incrementAndGet();}}
                catch(IOException failure){throw new UncheckedIOException(failure);}
            }));assertEquals(1,mutations.get());assertEquals("previous",Files.readString(target));
        }
    }
    @Test public void invalidColumnsAndForeignSelectionOrOrderLeaveTargetUntouched() throws Exception {
        try(var first=store(HEADER+row(1,"a"),0);var second=store(HEADER+row(2,"b"),0);var a=VariantFilter.select("",first,BUDGET,()->{});var b=VariantFilter.select("",second,BUDGET,()->{});var other=VariantFilter.select("POS>0",first,BUDGET,()->{});var order=VariantOrder.sort(first,other.handle(),1,true,BUDGET,()->{})) {
            Path target=temp.newFile().toPath();Files.writeString(target,"previous");
            assertThrows(IOException.class,()->VariantExport.vcf(first,b,target,BUDGET,()->{}));assertThrows(IOException.class,()->VariantExport.tsv(first,a,order,new int[]{1},target,BUDGET,()->{}));
            for(int[] columns:List.of(new int[]{},new int[]{1,1},new int[]{-1},new int[]{4096}))assertThrows(IllegalArgumentException.class,()->VariantExport.tsv(first,a,null,columns,target,BUDGET,()->{}));
            assertEquals("previous",Files.readString(target));assertEquals(1,a.handle().matches());
        }
    }
    @Test public void exportsRefuseOriginalAndOwnedCacheTargets() throws Exception {
        Path source=temp.newFile().toPath();Files.writeString(source,HEADER+row(1,"value"));byte[] bytes=Files.readAllBytes(source);
        try(var store=VariantStore.open(source,temp.newFolder().toPath(),(a,b)->{},()->{});var selection=VariantFilter.select("",store,BUDGET,()->{})) {
            assertThrows(IOException.class,()->VariantExport.vcf(store,selection,source,BUDGET,()->{}));assertArrayEquals(bytes,Files.readAllBytes(source));
            Path cache=store.operationHandle().directory();assertThrows(IOException.class,()->VariantExport.tsv(store,selection,null,new int[]{1},cache.resolve("output.tsv"),BUDGET,()->{}));
        }
    }
}
