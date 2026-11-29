package org.openkaryon.karyoforge.biology.variant;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openkaryon.karyoforge.data.process.OwnedJavaProcess;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPOutputStream;
import static org.junit.Assert.*;

public final class VariantOrderRuntimeTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static final Duration TIMEOUT=Duration.ofSeconds(30);
    private static final long BUDGET=256L*1024*1024;
    private Path source(String kind,String content)throws Exception {var path=temp.newFolder().toPath().resolve("literal ;$() source.vcf"+(kind.equals("plain")?"":".gz"));byte[] bytes=content.getBytes(StandardCharsets.UTF_8);if(kind.equals("gzip"))try(var output=new GZIPOutputStream(Files.newOutputStream(path))){output.write(bytes);}else if(kind.equals("bgzf"))Files.write(path,VariantStoreTest.block(bytes));else Files.write(path,bytes);return path;}
    private VariantRuntime.Session open(Path source,Path root)throws Exception{return VariantRuntime.open(source,root,VariantStoreTest.LIMITS,TIMEOUT,(a,b)->{},()->{});}
    private static void dispose(VariantRuntime.Session session)throws Exception{session.close();session.disposal().toCompletableFuture().get(15,TimeUnit.SECONDS);assertEquals(0,OwnedJavaProcess.activeChildren());}
    private static int column(VariantRuntime.Session session,String name){return java.util.stream.IntStream.range(0,session.summary().columns().size()).filter(index->session.summary().columns().get(index).name().equals(name)).findFirst().orElseThrow();}
    private static List<String> files(Path root)throws IOException{try(var paths=Files.walk(root)){return paths.filter(Files::isRegularFile).map(root::relativize).map(Path::toString).sorted().toList();}}
    private static boolean scratch(Path root){try{return files(root).stream().anyMatch(name->name.contains("sort-")&&name.endsWith(".tmp"));}catch(IOException error){return false;}}
    @Test public void actualWorkersSortAllSourceTransportsAndReadOrderedAndSourceBeforePages()throws Exception{
        for(String kind:List.of("plain","gzip","bgzf")){var path=source(kind,VariantFilterTest.SOURCE);byte[] original=Files.readAllBytes(path);var root=temp.newFolder().toPath();var session=open(path,root);
            try{var selected=session.select("POS != 2",BUDGET,TIMEOUT,()->{});int n=column(session,"N"),t=column(session,"T");var order=session.sort(selected,n,false,BUDGET,TIMEOUT,()->{});
                assertEquals(selected,order.selection());assertFalse(order.ascending());assertEquals(n,order.column());var page=session.page(order,0,200,new int[]{n,t},()->{});assertEquals(List.of(3,0,2,4),page.rows().stream().map(VariantRuntime.Row::index).toList());assertEquals("Infinity",page.rows().getFirst().cells().getFirst().text());
                var before=session.pageBefore(order,4,2,new int[]{t},()->{});assertEquals(2,before.first());assertEquals(4,before.next());assertEquals(List.of(2,4),before.rows().stream().map(VariantRuntime.Row::index).toList());assertEquals(List.of(3,4),session.pageBefore(selected,4,2,new int[]{t},()->{}).rows().stream().map(VariantRuntime.Row::index).toList());
                var text=session.sort(selected,t,true,BUDGET,TIMEOUT,()->{});assertEquals(List.of(0,2,3,4),session.page(text,0,200,new int[]{t},()->{}).rows().stream().map(VariantRuntime.Row::index).toList());assertEquals(List.of(0,2,3,4),session.page(selected,0,200,new int[]{n},()->{}).rows().stream().map(VariantRuntime.Row::index).toList());assertTrue(session.pageBefore(order,0,200,new int[]{t},()->{}).rows().isEmpty());assertFalse(scratch(root));
                session.release(text,()->{});session.release(order,()->{});session.release(selected,()->{});assertArrayEquals(original,Files.readAllBytes(path));
            }finally{dispose(session);}assertTrue(files(root).isEmpty());
        }
    }
    @Test public void foreignForgedReleasedAndDependentHandlesAreRejectedWithoutChangingOwnedViews()throws Exception{
        var path=source("plain",VariantFilterTest.SOURCE);var a=open(path,temp.newFolder().toPath());var b=open(path,temp.newFolder().toPath());
        try{var selected=a.select("",BUDGET,TIMEOUT,()->{});var other=b.select("",BUDGET,TIMEOUT,()->{});int n=column(a,"N");var order=a.sort(selected,n,true,BUDGET,TIMEOUT,()->{});assertThrows(IOException.class,()->a.release(selected,()->{}));assertThrows(IOException.class,()->a.sort(other,n,true,BUDGET,TIMEOUT,()->{}));assertThrows(IOException.class,()->b.page(order,0,1,new int[]{n},()->{}));assertThrows(IOException.class,()->a.page(new VariantOrder.Handle(selected,order.id(),n,false),0,1,new int[]{n},()->{}));assertThrows(IllegalArgumentException.class,()->a.sort(selected,1000,true,BUDGET,TIMEOUT,()->{}));assertEquals(0,OwnedJavaProcess.activeChildren());
            a.release(order,()->{});assertThrows(IOException.class,()->a.page(order,0,1,new int[]{n},()->{}));assertThrows(IOException.class,()->a.release(order,()->{}));a.release(selected,()->{});assertThrows(IOException.class,()->a.sort(selected,n,true,BUDGET,TIMEOUT,()->{}));assertEquals(5,a.page(0,1,new int[]{n},()->{}).totalRows());
        }finally{dispose(a);dispose(b);}
    }
    @Test public void byteLimitedBackwardPagesReturnTheImmediatelyPrecedingRowsInBothViews()throws Exception{
        var source=temp.newFile("wide.vcf").toPath();String value="v".repeat(6000);try(var output=Files.newBufferedWriter(source)){output.write("##fileformat=VCFv4.3\n");for(int col=0;col<80;col++)output.write("##INFO=<ID=T"+col+",Number=1,Type=String>\n");output.write("#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\n");for(int row=1;row<=20;row++){output.write("chr1\t"+row+"\t.\tA\tG\t.\tPASS\t");for(int col=0;col<80;col++){if(col>0)output.write(';');output.write("T"+col+"="+value);}output.write('\n');}}
        var session=open(source,temp.newFolder().toPath());try{var selected=session.select("",BUDGET,TIMEOUT,()->{});int[] columns=java.util.stream.IntStream.range(0,80).map(index->column(session,"T"+index)).toArray();var first=session.page(selected,0,100,columns,()->{});assertTrue(first.next()>0&&first.next()<20);var second=session.page(selected,first.next(),100,columns,()->{});var back=session.pageBefore(selected,second.next(),100,columns,()->{});assertEquals(second.first(),back.first());assertEquals(second.rows(),back.rows());assertTrue(back.rows().getFirst().cells().getFirst().clipped());
            var order=session.sort(selected,column(session,"POS"),false,BUDGET,TIMEOUT,()->{});var sortedFirst=session.page(order,0,100,columns,()->{});var sortedSecond=session.page(order,sortedFirst.next(),100,columns,()->{});var sortedBack=session.pageBefore(order,sortedSecond.next(),100,columns,()->{});assertEquals(sortedSecond.first(),sortedBack.first());assertEquals(sortedSecond.rows(),sortedBack.rows());assertEquals(19,sortedFirst.rows().getFirst().index());
        }finally{dispose(session);}
    }
    @Test public void sourceChangesBlockReadsButOrderAndSelectionReleaseRemainSourceIndependent()throws Exception{
        var path=source("plain",VariantFilterTest.SOURCE);var root=temp.newFolder().toPath();var session=open(path,root);try{var selected=session.select("",BUDGET,TIMEOUT,()->{});var order=session.sort(selected,column(session,"N"),true,BUDGET,TIMEOUT,()->{});Files.delete(path);assertThrows(IOException.class,()->session.page(order,0,1,new int[]{0},()->{}));session.release(order,()->{});session.release(selected,()->{});assertTrue(files(root).stream().noneMatch(name->name.contains("order-")||name.contains("filter-")));}finally{dispose(session);}
    }
    @Test public void cancellationAfterCompletedFilesBeforeAdoptionReclaimsOnlyTheNewOrder()throws Exception{
        var root=temp.newFolder().toPath();var session=open(source("plain",VariantFilterTest.SOURCE),root);try{var selected=session.select("",BUDGET,TIMEOUT,()->{});int n=column(session,"N");var old=session.sort(selected,n,true,BUDGET,TIMEOUT,()->{});var before=files(root);var entered=new AtomicBoolean();
            assertThrows(CancellationException.class,()->session.sort(selected,n,false,BUDGET,TIMEOUT,()->{try{if(files(root).stream().anyMatch(name->name.contains("order-")&&name.endsWith(".meta")&&!before.contains(name))){entered.set(true);throw new CancellationException();}}catch(IOException error){throw new java.io.UncheckedIOException(error);}}));assertTrue(entered.get());assertEquals(before,files(root));assertEquals(5,session.page(old,0,200,new int[]{n},()->{}).rows().size());assertEquals(0,OwnedJavaProcess.activeChildren());
        }finally{dispose(session);}
    }
    @Test public void ownedDeadlinesAndActiveCancellationOrCloseReclaimScratchAndPreservePriorResults()throws Exception{
        var path=temp.newFile("heavy.vcf").toPath();try(var output=Files.newBufferedWriter(path)){output.write(VariantFilterTest.HEADER);String prefix="a".repeat(60000);for(int row=0;row<512;row++)output.write(VariantOrderTest.row(row+1,Integer.toString(row),prefix+String.format("%05d",512-row)));}
        for(int mode=0;mode<3;mode++){var root=temp.newFolder().toPath();var session=open(path,root);try{var selected=session.select("",BUDGET,TIMEOUT,()->{});int t=column(session,"T");var before=files(root);var entered=new AtomicBoolean();int action=mode;long started=System.nanoTime();
                if(mode==0){var error=assertThrows(IOException.class,()->session.sort(selected,t,true,BUDGET,Duration.ofSeconds(3),()->{if(scratch(root))entered.set(true);}));assertTrue(error.getMessage(),error.getMessage().contains("deadline"));assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()-started)<12);}
                else assertThrows(CancellationException.class,()->session.sort(selected,t,true,BUDGET,TIMEOUT,()->{if(scratch(root)){entered.set(true);if(action==2)session.close();else throw new CancellationException();}}));assertTrue(entered.get());assertEquals(0,OwnedJavaProcess.activeChildren());
                if(mode!=2){assertEquals(before,files(root));assertEquals(1,session.page(selected,0,1,new int[]{t},()->{}).rows().size());}else{session.disposal().toCompletableFuture().get(15,TimeUnit.SECONDS);assertTrue(files(root).isEmpty());}
            }finally{dispose(session);}}
    }
}
