package org.openkaryon.karyoforge.biology.variant;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openkaryon.karyoforge.data.process.OwnedJavaProcess;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPOutputStream;
import static org.junit.Assert.*;

public final class VariantFilterRuntimeTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private Path source(String kind, String content) throws Exception {
        Path source=temp.newFolder().toPath().resolve("literal ;$() source.vcf"+(kind.equals("plain")?"":".gz"));byte[] bytes=content.getBytes(StandardCharsets.UTF_8);
        if(kind.equals("gzip"))try(var output=new GZIPOutputStream(Files.newOutputStream(source))){output.write(bytes);}
        else if(kind.equals("bgzf"))Files.write(source,VariantStoreTest.block(bytes));else Files.write(source,bytes);return source;
    }
    private VariantRuntime.Session open(Path source,Path root) throws Exception {return VariantRuntime.open(source,root,VariantStoreTest.LIMITS,TIMEOUT,(fraction,rows)->{},()->{});}
    private static void dispose(VariantRuntime.Session session) throws Exception {session.close();session.disposal().toCompletableFuture().get(10,TimeUnit.SECONDS);assertEquals(0,OwnedJavaProcess.activeChildren());}
    private static int column(VariantRuntime.Session session,String name) {return java.util.stream.IntStream.range(0,session.summary().columns().size()).filter(index->session.summary().columns().get(index).name().equals(name)).findFirst().orElseThrow();}
    private static List<String> files(Path root) throws IOException {try(var paths=Files.walk(root)){return paths.filter(Files::isRegularFile).map(root::relativize).map(Path::toString).sorted().toList();}}
    private static boolean intermediate(Path root) {try{return files(root).stream().anyMatch(name->name.matches(".*filter-[a-f0-9-]{36}\\.tmp"));}catch(IOException absent){return false;}}
    private static String slowSource() {return VariantFilterTest.HEADER+"chr1\t1\tslow\tA\tC\t.\tPASS\tT="+"a".repeat(10000)+"\n";}
    private static final String SLOW="T ~ 'a+a+a+a+a+a+a+a+b'";
    @Test public void realWorkersFilterAllTransportsAndReadSparseSourceRowsInOneBoundedPage() throws Exception {
        for(String kind:List.of("plain","gzip","bgzf")) {
            Path source=source(kind,VariantFilterTest.SOURCE),root=temp.newFolder().toPath();byte[] original=Files.readAllBytes(source);var session=open(source,root);
            try {
                var selected=session.select("N >= 0.2 or T is missing",1024*1024,TIMEOUT,()->{});assertEquals(5,selected.rows());assertEquals(3,selected.matches());int t=column(session,"T"),n=column(session,"N");
                var page=session.page(selected,0,200,new int[]{t,n},()->{});assertEquals(selected,page.selection());assertEquals(3,page.next());assertEquals(List.of(0,3,4),page.rows().stream().map(VariantRuntime.Row::index).toList());assertEquals("Alpha_beta&gamma",page.rows().getFirst().cells().getFirst().text());assertEquals("0.1,0.3",page.rows().getFirst().cells().get(1).text());assertArrayEquals(new int[]{t,n},page.columns());
                assertTrue(session.page(selected,3,2,new int[]{n},()->{}).rows().isEmpty());assertThrows(IOException.class,()->session.page(selected,4,1,new int[]{n},()->{}));assertThrows(IOException.class,()->session.page(selected,0,1,new int[]{1000},()->{}));assertEquals(0,session.page(selected,0,1,new int[]{t},()->{}).rows().getFirst().index());
                session.release(selected,()->{});assertThrows(IOException.class,()->session.page(selected,0,1,new int[]{t},()->{}));assertEquals(5,session.page(0,1,new int[]{t},()->{}).totalRows());
            }finally{dispose(session);}assertArrayEquals(original,Files.readAllBytes(source));assertTrue(files(root).isEmpty());
        }
    }
    @Test public void syntaxAndWriteBudgetFailuresRetainPreviousSelectionAndExactErrorPositions() throws Exception {
        Path root=temp.newFolder().toPath();var session=open(source("plain",VariantFilterTest.SOURCE),root);
        try {
            var accepted=session.select("POS > 0",1024*1024,TIMEOUT,()->{});var before=files(root);
            var error=assertThrows(VariantFilter.SyntaxError.class,()->session.select("POS < 0 and absent = yes",1024*1024,TIMEOUT,()->{}));assertEquals(12,error.position());assertTrue(error.getMessage().contains("no column absent"));
            for(String expression:List.of("N = rare","T ~ '['","T < 3"))assertThrows(VariantFilter.SyntaxError.class,()->session.select(expression,1024*1024,TIMEOUT,()->{}));
            assertThrows(IOException.class,()->session.select("POS > 0",1,TIMEOUT,()->{}));assertThrows(IllegalArgumentException.class,()->session.select("x".repeat(65537),1024*1024,TIMEOUT,()->{}));assertEquals(before,files(root));assertEquals(5,session.page(accepted,0,200,new int[]{column(session,"POS")},()->{}).rows().size());
        }finally{dispose(session);}
    }
    @Test public void aRealCatastrophicRegexHitsItsOwnedDeadlineAndReclaimsOnlyItsNewSelection() throws Exception {
        Path root=temp.newFolder().toPath();var session=open(source("plain",slowSource()),root);
        try {
            var accepted=session.select("POS > 0",1024*1024,TIMEOUT,()->{});var before=files(root);var entered=new AtomicBoolean();long started=System.nanoTime();
            var failure=assertThrows(IOException.class,()->session.select(SLOW,1024*1024,Duration.ofSeconds(2),()->{if(intermediate(root))entered.set(true);}));
            assertTrue(failure.getMessage(),failure.getMessage().contains("deadline"));assertTrue(entered.get());assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()-started)<10);assertEquals(0,OwnedJavaProcess.activeChildren());assertEquals(before,files(root));assertEquals(1,session.page(accepted,0,1,new int[]{column(session,"T")},()->{}).rows().size());
        }finally{dispose(session);}
    }
    @Test public void cancellationAndSessionCloseTerminateActiveRegexWorkAndRemoveAbandonedMasks() throws Exception {
        for(boolean close:List.of(false,true)) {
            Path root=temp.newFolder().toPath();var session=open(source("plain",slowSource()),root);
            try {
                var accepted=session.select("",1024*1024,TIMEOUT,()->{});var before=files(root);var entered=new AtomicBoolean();
                assertThrows(CancellationException.class,()->session.select(SLOW,1024*1024,TIMEOUT,()->{if(intermediate(root)){entered.set(true);if(close)session.close();else throw new CancellationException();}}));assertTrue(entered.get());assertEquals(0,OwnedJavaProcess.activeChildren());
                if(close){session.disposal().toCompletableFuture().get(10,TimeUnit.SECONDS);assertTrue(files(root).isEmpty());}else{assertEquals(before,files(root));assertEquals(1,session.page(accepted,0,1,new int[]{column(session,"POS")},()->{}).rows().size());}
            }finally{dispose(session);}
        }
    }
    @Test public void cancellationAfterCommittedMetadataBeforeAdoptionReclaimsTheExactNewResult() throws Exception {
        Path root=temp.newFolder().toPath();var session=open(source("plain",VariantFilterTest.SOURCE),root);
        try {
            var accepted=session.select("POS > 0",1024*1024,TIMEOUT,()->{});var before=files(root);var savedBeforeReply=new AtomicBoolean();
            assertThrows(CancellationException.class,()->session.select("POS > 1",1024*1024,TIMEOUT,()->{
                try(var paths=Files.walk(root)) {
                    for(Path path:paths.filter(Files::isRegularFile).toList()) {
                        String name=path.getFileName().toString();
                        if(name.matches("filter-[a-f0-9-]{36}\\.meta")&&!name.equals("filter-"+accepted.id()+".meta")&&Files.size(path)>=116){savedBeforeReply.set(true);throw new CancellationException();}
                    }
                }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
            }));
            assertTrue(savedBeforeReply.get());assertEquals(0,OwnedJavaProcess.activeChildren());assertEquals(before,files(root));assertEquals(5,session.page(accepted,0,200,new int[]{column(session,"POS")},()->{}).rows().size());
        }finally{dispose(session);}
    }
    @Test public void foreignForgedAndReleasedHandlesNeverStartAWorkerOrChangeAnotherSession() throws Exception {
        Path source=source("plain",VariantFilterTest.SOURCE);var first=open(source,temp.newFolder().toPath());var second=open(source,temp.newFolder().toPath());
        try {
            var selected=first.select("POS > 0",1024*1024,TIMEOUT,()->{});var wrong=new VariantSelection.Handle(selected.cache(),selected.id(),selected.rows(),selected.matches(),"POS > 1");var started=new AtomicBoolean();Runnable check=()->{if(OwnedJavaProcess.activeChildren()>0)started.set(true);};
            assertThrows(IOException.class,()->second.page(selected,0,1,new int[]{0},check));assertThrows(IOException.class,()->first.page(wrong,0,1,new int[]{0},check));assertThrows(IOException.class,()->second.release(selected,check));first.release(selected,check);assertThrows(IOException.class,()->first.page(selected,0,1,new int[]{0},check));assertFalse(started.get());assertEquals(5,second.page(0,1,new int[]{0},()->{}).totalRows());
        }finally{dispose(first);dispose(second);}
    }
    @Test public void clippedFilteredPagesContinueAtMatchOrdinalsWithinTheCombinedTextBudget() throws Exception {
        var header=new StringBuilder("##fileformat=VCFv4.3\n");var info=new StringBuilder();String value="é🙂".repeat(700);
        for(int index=0;index<256;index++){header.append("##INFO=<ID=X").append(index).append(",Number=1,Type=String>\n");if(index>0)info.append(';');info.append('X').append(index).append('=').append(value);}
        header.append("#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\n");var content=new StringBuilder(header);for(int index=0;index<3;index++)content.append("chr1\t").append(index+1).append("\t.\tA\tC\t.\tPASS\t").append(info).append('\n');
        var session=open(source("plain",content.toString()),temp.newFolder().toPath());
        try {
            var selected=session.select(null,8*1024*1024,TIMEOUT,()->{});int[] columns=java.util.stream.IntStream.range(0,256).map(index->column(session,"X"+index)).toArray();var page=session.page(selected,0,3,columns,()->{});assertEquals(2,page.next());assertEquals(2,page.rows().size());assertTrue(page.rows().getFirst().cells().getFirst().clipped());assertFalse(page.rows().getFirst().cells().getFirst().text().contains("�"));var last=session.page(selected,page.next(),3,columns,()->{});assertEquals(3,last.next());assertEquals(2,last.rows().getFirst().index());
        }finally{dispose(session);}
    }
    @Test public void sessionRetentionLimitRejectsBeforeLaunchAndExplicitReleaseRestoresCapacity() throws Exception {
        var session=open(source("plain",VariantFilterTest.HEADER),temp.newFolder().toPath());
        try {
            var handles=new ArrayList<VariantSelection.Handle>();for(int index=0;index<64;index++)handles.add(session.select("",65536,TIMEOUT,()->{}));var started=new AtomicBoolean();assertThrows(IOException.class,()->session.select("",65536,TIMEOUT,()->{if(OwnedJavaProcess.activeChildren()>0)started.set(true);}));assertFalse(started.get());session.release(handles.removeLast(),()->{});handles.add(session.select("",65536,TIMEOUT,()->{}));for(var handle:handles)session.release(handle,()->{});
        }finally{dispose(session);}
    }
    @Test public void releasingOwnedSelectionsDoesNotRequireTheOriginalSourceToStillExist() throws Exception {
        Path source=source("plain",VariantFilterTest.SOURCE),root=temp.newFolder().toPath();var session=open(source,root);
        try {var selected=session.select("",65536,TIMEOUT,()->{});Files.delete(source);assertThrows(IOException.class,()->session.page(selected,0,1,new int[]{0},()->{}));session.release(selected,()->{});assertTrue(files(root).stream().noneMatch(name->name.contains("filter-")));}
        finally{dispose(session);}assertTrue(files(root).isEmpty());
    }
}
