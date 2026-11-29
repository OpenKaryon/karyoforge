package org.openkaryon.karyoforge.biology.variant;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openkaryon.karyoforge.data.process.OwnedJavaProcess;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import static org.junit.Assert.*;

public final class VariantExportRuntimeTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    static final long BUDGET=512L*1024*1024;static final Duration TIMEOUT=Duration.ofSeconds(60);
    Path source(int kind,String text)throws Exception {Path source=temp.newFolder().toPath().resolve("literal ;$() source.vcf"+(kind==0?"":".gz"));byte[] bytes=text.getBytes(StandardCharsets.UTF_8);if(kind==1)try(var out=new GZIPOutputStream(Files.newOutputStream(source))){out.write(bytes);}else if(kind==2)Files.write(source,VariantStoreTest.block(bytes));else Files.write(source,bytes);return source;}
    VariantRuntime.Session open(Path source,Path cache)throws Exception {return VariantRuntime.open(source,cache,new VariantStore.Limits(BUDGET,1,1,65536,2),TIMEOUT,(a,b)->{},()->{});}
    static void dispose(VariantRuntime.Session session)throws Exception {session.close();session.disposal().toCompletableFuture().get(15,TimeUnit.SECONDS);assertEquals(0,OwnedJavaProcess.activeChildren());}
    static List<String> files(Path root)throws IOException {try(var paths=Files.walk(root)){return paths.filter(Files::isRegularFile).map(root::relativize).map(Path::toString).sorted().toList();}}
    static int column(VariantRuntime.Session session,String name){return java.util.stream.IntStream.range(0,session.summary().columns().size()).filter(index->session.summary().columns().get(index).name().equals(name)).findFirst().orElseThrow();}
    VariantExport.Result export(VariantRuntime.Session session,VariantSelection.Handle selected,VariantOrder.Handle order,int[]columns,VariantExport.Format format,Path target,Runnable check,Runnable before)throws Exception {return session.export(selected,order,columns,format,target,BUDGET,TIMEOUT,check,before);}
    @Test public void actualWorkersExportPlainGzipAndBgzfSourcesInSourceAndCompleteTableOrder()throws Exception {
        for(int kind=0;kind<3;kind++) {Path path=source(kind,VariantFilterTest.SOURCE),root=temp.newFolder().toPath();byte[] original=Files.readAllBytes(path);var session=open(path,root);
            try {var selected=session.select("POS != 2",BUDGET,TIMEOUT,()->{});var order=session.sort(selected,1,false,BUDGET,TIMEOUT,()->{});var before=files(root);
                for(var format:VariantExport.Format.values()) {Path target=temp.newFile().toPath();int[]columns=format==VariantExport.Format.TSV?new int[]{column(session,"T"),1}:new int[0];var result=export(session,selected,format==VariantExport.Format.TSV?order:null,columns,format,target,()->{},()->assertEquals(0,OwnedJavaProcess.activeChildren()));
                    assertEquals(4,result.rows());assertEquals(Files.size(target),result.bytes());assertEquals(VariantExportTest.digest(target),result.sha256());String text;
                    if(format==VariantExport.Format.BGZF){assertTrue(VariantSource.bgzf(target));try(var input=new GZIPInputStream(Files.newInputStream(target))){text=new String(input.readAllBytes(),StandardCharsets.UTF_8);}}
                    else text=Files.readString(target);
                    if(format==VariantExport.Format.TSV){assertTrue(text.startsWith("T\tPOS\n\t5\n"));assertTrue(text.endsWith("Alpha_beta&gamma\t1\n"));}
                    else {assertTrue(text.contains("##KaryoForgeFilter=\"POS != 2\"\n#CHROM"));assertTrue(text.indexOf("chr1\t1\t")<text.indexOf("chr3\t5\t"));assertFalse(text.contains("id-B"));}
                    assertEquals(before,files(root));
                }
                assertArrayEquals(original,Files.readAllBytes(path));assertEquals(4,session.page(selected,0,200,new int[]{1},()->{}).rows().size());
            }finally{dispose(session);}assertTrue(files(root).isEmpty());
        }
    }
    @Test public void completeLongCellsAndEmptySelectionsAreNotClippedOrLimitedToTheCurrentPage()throws Exception {
        String longText="x".repeat(12000)+"%09a%0Ab";Path path=source(0,VariantExportTest.HEADER+VariantExportTest.row(1,longText)+VariantExportTest.row(2,"value"));var session=open(path,temp.newFolder().toPath());
        try{var selected=session.select("",BUDGET,TIMEOUT,()->{});Path target=temp.newFile().toPath();export(session,selected,null,new int[]{column(session,"T"),1},VariantExport.Format.TSV,target,()->{},()->{});assertTrue(Files.readString(target).contains("x".repeat(12000)+" a b\t1\n"));
            var empty=session.select("POS>1000",BUDGET,TIMEOUT,()->{});assertEquals(0,export(session,empty,null,new int[]{1},VariantExport.Format.TSV,target,()->{},()->{}).rows());assertEquals("POS\n",Files.readString(target));
        }finally{dispose(session);}
    }
    @Test public void unknownForeignForgedReleasedAndInvalidViewRequestsCannotWriteTheTarget()throws Exception {
        Path path=source(0,VariantFilterTest.SOURCE),target=temp.newFile().toPath();Files.writeString(target,"previous");var a=open(path,temp.newFolder().toPath());var b=open(path,temp.newFolder().toPath());
        try{var selected=a.select("",BUDGET,TIMEOUT,()->{});var foreign=b.select("",BUDGET,TIMEOUT,()->{});var order=a.sort(selected,1,false,BUDGET,TIMEOUT,()->{});
            assertThrows(IOException.class,()->export(a,foreign,null,new int[0],VariantExport.Format.VCF,target,()->{},()->{}));
            var forged=new VariantSelection.Handle(selected.cache(),selected.id(),selected.rows(),selected.matches(),"POS>0");assertThrows(IOException.class,()->export(a,forged,null,new int[0],VariantExport.Format.VCF,target,()->{},()->{}));
            assertThrows(IllegalArgumentException.class,()->export(a,selected,order,new int[0],VariantExport.Format.VCF,target,()->{},()->{}));assertThrows(IllegalArgumentException.class,()->export(a,selected,null,new int[]{4095},VariantExport.Format.TSV,target,()->{},()->{}));
            a.release(order,()->{});assertThrows(IOException.class,()->export(a,selected,order,new int[]{1},VariantExport.Format.TSV,target,()->{},()->{}));a.release(selected,()->{});assertThrows(IOException.class,()->export(a,selected,null,new int[0],VariantExport.Format.VCF,target,()->{},()->{}));assertEquals("previous",Files.readString(target));assertEquals(0,OwnedJavaProcess.activeChildren());
        }finally{dispose(a);dispose(b);}
    }
    @Test public void publicationCancellationAndChangedSourceOrTargetPreservePriorFilesAndCompletedViews()throws Exception {
        Path path=source(0,VariantFilterTest.SOURCE),root=temp.newFolder().toPath(),directory=temp.newFolder().toPath(),target=directory.resolve("output.vcf");Files.writeString(target,"previous");var session=open(path,root);
        try{var selected=session.select("",BUDGET,TIMEOUT,()->{});var before=files(root);var reached=new AtomicBoolean();
            assertThrows(CancellationException.class,()->export(session,selected,null,new int[0],VariantExport.Format.VCF,target,()->{},()->{assertEquals(0,OwnedJavaProcess.activeChildren());reached.set(true);throw new CancellationException();}));assertTrue(reached.get());assertEquals("previous",Files.readString(target));assertEquals(before,files(root));
            var edited=new AtomicBoolean();assertThrows(IOException.class,()->export(session,selected,null,new int[0],VariantExport.Format.VCF,target,()->{},()->{if(edited.compareAndSet(false,true))try{Files.writeString(target,"user target edit");}catch(IOException e){throw new UncheckedIOException(e);}}));assertEquals("user target edit",Files.readString(target));assertEquals(before,files(root));assertEquals(5,session.page(selected,0,100,new int[]{1},()->{}).rows().size());
            var changed=new AtomicBoolean();assertThrows(IOException.class,()->export(session,selected,null,new int[0],VariantExport.Format.VCF,target,()->{},()->{if(changed.compareAndSet(false,true))try{Files.writeString(path,"\n",StandardOpenOption.APPEND);}catch(IOException e){throw new UncheckedIOException(e);}}));assertEquals("user target edit",Files.readString(target));assertEquals(before,files(root));
            try(var entries=Files.list(directory)){assertEquals(List.of(target),entries.toList());}
        }finally{dispose(session);}
    }
    @Test public void completedWorkerOutputStillHonorsParentPublicationDeadline()throws Exception {
        Path path=source(0,VariantFilterTest.SOURCE),root=temp.newFolder().toPath(),target=temp.newFile().toPath();Files.writeString(target,"previous");var session=open(path,root);
        try{var selected=session.select("",BUDGET,TIMEOUT,()->{});var before=files(root);var reached=new AtomicBoolean();var failure=assertThrows(IOException.class,()->session.export(selected,null,new int[0],VariantExport.Format.VCF,target,BUDGET,Duration.ofSeconds(3),()->{},()->{assertEquals(0,OwnedJavaProcess.activeChildren());reached.set(true);java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(3100));}));assertTrue(reached.get());assertTrue(failure.getMessage().contains("deadline"));assertEquals("previous",Files.readString(target));assertEquals(before,files(root));
        }finally{dispose(session);}
    }
    @Test public void byteBudgetsSourceAliasesAndCacheTargetsAreRejectedWithoutReplacingOutput()throws Exception {
        Path path=source(0,VariantFilterTest.SOURCE),root=temp.newFolder().toPath(),target=temp.newFile().toPath();Files.writeString(target,"previous");byte[] original=Files.readAllBytes(path);var session=open(path,root);
        try{var selected=session.select("",BUDGET,TIMEOUT,()->{});var before=files(root);assertThrows(IOException.class,()->session.export(selected,null,new int[0],VariantExport.Format.VCF,target,50,TIMEOUT,()->{},()->{}));assertEquals("previous",Files.readString(target));assertEquals(before,files(root));
            assertThrows(IOException.class,()->export(session,selected,null,new int[0],VariantExport.Format.VCF,path,()->{},()->{}));Path alias=path.resolveSibling("alias.vcf");Files.createLink(alias,path);assertThrows(IOException.class,()->export(session,selected,null,new int[0],VariantExport.Format.VCF,alias,()->{},()->{}));
            Path cache;try(var entries=Files.list(root)){cache=entries.findFirst().orElseThrow();}assertThrows(IOException.class,()->export(session,selected,null,new int[0],VariantExport.Format.VCF,cache.resolve("out.vcf"),()->{},()->{}));assertArrayEquals(original,Files.readAllBytes(path));
        }finally{dispose(session);}
    }
    @Test public void activeChildCancellationDeadlineAndSessionCloseReclaimOnlyOwnedExports()throws Exception {
        Path path=temp.newFile().toPath();try(var writer=Files.newBufferedWriter(path)){writer.write(VariantExportTest.HEADER);String text="v".repeat(800);for(int row=1;row<=300000;row++)writer.write(VariantExportTest.row(row,text));}
        Path root=temp.newFolder().toPath(),directory=temp.newFolder().toPath(),target=directory.resolve("out.vcf");Files.writeString(target,"previous");var session=open(path,root);
        try{var selected=session.select("",BUDGET,TIMEOUT,()->{});var before=files(root);var live=new AtomicBoolean();
            assertThrows(CancellationException.class,()->export(session,selected,null,new int[0],VariantExport.Format.VCF,target,()->{if(activeArtifact(root)){live.set(OwnedJavaProcess.activeChildren()>0);throw new CancellationException();}},()->{}));assertTrue(live.get());assertEquals(0,OwnedJavaProcess.activeChildren());assertEquals(before,files(root));assertEquals("previous",Files.readString(target));
            var failure=assertThrows(IOException.class,()->session.export(selected,null,new int[0],VariantExport.Format.BGZF,target,BUDGET,Duration.ofSeconds(1),()->{},()->{}));assertTrue(failure.getMessage().toLowerCase(Locale.ROOT).contains("deadline"));assertEquals(before,files(root));assertEquals("previous",Files.readString(target));
            var closing=new AtomicBoolean();assertThrows(CancellationException.class,()->export(session,selected,null,new int[0],VariantExport.Format.VCF,target,()->{if(activeArtifact(root)){closing.set(true);session.close();}},()->{}));assertTrue(closing.get());assertEquals("previous",Files.readString(target));
        }finally{dispose(session);}assertTrue(files(root).isEmpty());try(var entries=Files.list(directory)){assertEquals(List.of(target),entries.toList());}
    }
    static boolean activeArtifact(Path root) {try(var paths=Files.walk(root)){return paths.anyMatch(path->{try{return path.getFileName().toString().startsWith("export-")&&Files.isRegularFile(path)&&Files.size(path)>65536;}catch(IOException e){throw new UncheckedIOException(e);}});}catch(IOException e){throw new UncheckedIOException(e);}}
}
