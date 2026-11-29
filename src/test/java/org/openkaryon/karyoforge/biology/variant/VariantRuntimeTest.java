package org.openkaryon.karyoforge.biology.variant;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openkaryon.karyoforge.data.process.OwnedJavaProcess;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;
import static org.junit.Assert.*;

public final class VariantRuntimeTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private Path source(String mode) throws Exception {
        Path source=temp.newFolder().toPath().resolve("literal ;$() source.vcf"+(mode.equals("plain")?"":".gz"));byte[] bytes=VariantStoreTest.fixture();
        if(mode.equals("gzip"))try(var output=new GZIPOutputStream(Files.newOutputStream(source))){output.write(bytes);}
        else if(mode.equals("bgzf"))Files.write(source,VariantStoreTest.block(bytes));else Files.write(source,bytes);return source;
    }
    private VariantRuntime.Session open(Path source,Path root) throws Exception {return VariantRuntime.open(source,root,VariantStoreTest.LIMITS,Duration.ofSeconds(30),(fraction,rows)->{},()->{});}
    @Test public void actualWorkersImportDescribeAndPageAllThreeTransportsWithSourceColumnOrder() throws Exception {
        for(String mode:List.of("plain","gzip","bgzf")) {
            Path source=source(mode),root=temp.newFolder().toPath();byte[] before=Files.readAllBytes(source);var session=open(source,root);
            try {
                var summary=session.summary();assertEquals(4,summary.rows());assertEquals(46,summary.columns().size());assertEquals(mode.equals("gzip"),summary.decompressed());assertEquals(summary,session.refresh(()->{}));int symbol=-1,score=-1;
                for(int index=0;index<summary.columns().size();index++){if(summary.columns().get(index).name().equals("SYMBOL"))symbol=index;if(summary.columns().get(index).name().equals("PolyPhen_score"))score=index;}
                var page=session.page(0,2,new int[]{score,symbol},()->{});assertEquals(2,page.rows().size());assertEquals("0.01",page.rows().get(0).cells().get(0).text());assertEquals("GENE_B",page.rows().get(0).cells().get(1).text());assertTrue(page.rows().getFirst().note().contains("MANE_SELECT"));assertEquals("GENE_C",page.rows().get(1).cells().get(1).text());
                assertTrue(session.page(4,2,new int[]{symbol},()->{}).rows().isEmpty());assertThrows(IOException.class,()->session.page(5,1,new int[]{0},()->{}));assertThrows(IOException.class,()->session.page(0,1,new int[]{1000},()->{}));assertEquals("GENE_B",session.page(0,1,new int[]{symbol},()->{}).rows().getFirst().cells().getFirst().text());
            } finally {session.close();session.disposal().toCompletableFuture().get(10,TimeUnit.SECONDS);}
            assertArrayEquals(before,Files.readAllBytes(source));try(var files=Files.list(root)){assertEquals(0,files.count());}assertEquals(0,OwnedJavaProcess.activeChildren());
        }
    }
    @Test public void failedAndCancelledImportsReclaimOnlyTheirOwnHandles() throws Exception {
        Path root=temp.newFolder().toPath();Files.writeString(root.resolve("keep.txt"),"retain");Path source=source("plain");Files.writeString(source,"malformed\n");assertThrows(IOException.class,()->open(source,root));
        Path valid=source("plain");assertThrows(CancellationException.class,()->VariantRuntime.open(valid,root,VariantStoreTest.LIMITS,Duration.ofSeconds(30),(fraction,rows)->{},()->{if(OwnedJavaProcess.activeChildren(OwnedJavaProcess.Profile.VARIANT)>0)throw new CancellationException();}));
        try(var files=Files.list(root)){assertEquals(List.of(root.resolve("keep.txt")),files.toList());}assertEquals(0,OwnedJavaProcess.activeChildren());
    }
    @Test public void changedSourcesAndClosedSessionsCannotReturnNewPages() throws Exception {
        Path source=source("plain"),root=temp.newFolder().toPath();var session=open(source,root);
        Files.setLastModifiedTime(source,java.nio.file.attribute.FileTime.fromMillis(Files.getLastModifiedTime(source).toMillis()+5000));assertThrows(IOException.class,()->session.page(0,1,new int[]{0},()->{}));session.close();assertThrows(CancellationException.class,()->session.page(0,1,new int[]{0},()->{}));session.disposal().toCompletableFuture().get(10,TimeUnit.SECONDS);assertEquals(4,session.summary().rows());
    }
    @Test public void oversizedCellValuesAreClippedWithAnExplicitFlagAtCompleteUtf8Boundaries() throws Exception {
        Path source=temp.newFile("long.vcf").toPath(),root=temp.newFolder().toPath();Files.writeString(source,"##fileformat=VCFv4.3\n##INFO=<ID=NOTE,Number=1,Type=String>\n#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\nchr1\t1\t.\tA\tC\t.\t.\tNOTE="+"é🙂".repeat(2000)+"\n");var session=open(source,root);
        try {int column=java.util.stream.IntStream.range(0,session.summary().columns().size()).filter(index->session.summary().columns().get(index).name().equals("NOTE")).findFirst().orElseThrow();var cell=session.page(0,1,new int[]{column},()->{}).rows().getFirst().cells().getFirst();assertTrue(cell.clipped());assertTrue(cell.text().getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=4096);assertFalse(cell.text().contains("�"));}
        finally{session.close();session.disposal().toCompletableFuture().get(10,TimeUnit.SECONDS);}
    }
    @Test public void closingAnActiveSessionCancelsItsWorkerAndReclaimsTheCacheAsynchronously() throws Exception {
        Path source=source("plain"),root=temp.newFolder().toPath();var session=open(source,root);
        assertThrows(CancellationException.class,()->session.page(0,2,new int[]{0},()->{if(OwnedJavaProcess.activeChildren(OwnedJavaProcess.Profile.VARIANT)>0)session.close();}));
        session.close();session.disposal().toCompletableFuture().get(10,TimeUnit.SECONDS);assertEquals(0,OwnedJavaProcess.activeChildren());try(var files=Files.list(root)){assertEquals(0,files.count());}assertEquals(4,session.summary().rows());
    }
}
