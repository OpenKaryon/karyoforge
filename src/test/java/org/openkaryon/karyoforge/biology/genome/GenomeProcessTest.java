package org.openkaryon.karyoforge.biology.genome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public final class GenomeProcessTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    private static final GenomeRegion REGION = new GenomeRegion("chr1",1,4);
    private GenomeResult run(String... args) throws IOException { return GenomeProcess.execute(GenomeProbe.class,List.of(args),REGION,()->{},Duration.ofSeconds(15)); }
    private static boolean ready(Path path) { try{return Files.size(path)>0;}catch(IOException ignored){return false;} }
    private static long pid(Path path) throws IOException { return Long.parseLong(Files.readString(path)); }
    private static void dead(Path path) throws Exception { if(ready(path))assertFalse("Owned process remains alive",ProcessHandle.of(pid(path)).map(ProcessHandle::isAlive).orElse(false)); }

    @Test public void actualCurrentJavaWorkerQueriesItsExistingFastaIndex() throws Exception {
        var source=files.newFile("indexed.fa").toPath();Files.writeString(source,">chr1\nacgt\n");
        var index=Path.of(source+".fai");Files.writeString(index,"chr1\t4\t6\t4\t5\n");Files.setLastModifiedTime(index,Files.getLastModifiedTime(source));
        var result=GenomeProcess.query(source,REGION,()->{});
        assertEquals("ACGT",result.items().getFirst().detail());assertEquals(4,result.dataBytes());assertEquals(0,GenomeProcess.activeChildren());
    }
    @Test public void literalArgumentsAndHeapCapsReachTheActualChild() throws Exception {
        var result=run("describe","two words","","literal;$()");var detail=result.items().getFirst().detail();
        long usable = Long.parseLong(detail.substring("heap=".length(), detail.indexOf(';')));
        assertTrue(detail, usable > 0 && usable <= 192L * 1024 * 1024);
        assertTrue(detail, detail.contains(";configuredHeap=" + (192L * 1024 * 1024) + ";"));
        assertTrue(detail,detail.contains("args=two words||literal;$()"));
        for(String option:List.of("-Xmx192m","-Xss512k","-XX:+UseSerialGC","-XX:TieredStopAtLevel=1","-XX:MaxMetaspaceSize=64m","-XX:MaxDirectMemorySize=32m","-XX:ReservedCodeCacheSize=32m"))assertTrue(detail,detail.contains(option));
        assertEquals(0,GenomeProcess.activeChildren());
    }
    @Test public void actualNestedLaunchRemovesAmbientJavaOptionsAndClasspath() throws Exception {
        var builder=new ProcessBuilder(GenomeProbe.java(),"-Xmx64m","-cp",GenomeClasspath.build(GenomeProbe.class,List.of()),GenomeProbe.class.getName(),"parent");
        builder.environment().put("JAVA_TOOL_OPTIONS","-Dorg.openkaryon.karyoforge.genome.ambient=unexpected");
        builder.environment().put("JDK_JAVA_OPTIONS","-Dorg.openkaryon.karyoforge.genome.ambient2=unexpected");
        builder.environment().put("CLASSPATH",files.getRoot().toPath().resolve("unrelated ambient classpath").toString());
        var process=builder.start();
        var stderr=Thread.ofVirtual().start(()->{try{process.getErrorStream().transferTo(java.io.OutputStream.nullOutputStream());}catch(IOException ignored){}});
        try{
            var result=GenomeWire.read(process.getInputStream());assertTrue(process.waitFor(25,TimeUnit.SECONDS));assertEquals(0,process.exitValue());
            assertTrue(result.items().getFirst().detail().contains("ambient=null;ambient2=null"));
        }finally{if(process.isAlive())process.destroyForcibly();process.waitFor(5,TimeUnit.SECONDS);stderr.join(5000);}
    }
    @Test public void cancellationTerminatesOwnedDescendantsAndPreservesAnIndependentProcess() throws Exception {
        var controlPid=files.newFile("control.pid").toPath();
        var independent=new ProcessBuilder(GenomeProbe.java(),"-Xmx32m","-cp",GenomeClasspath.build(GenomeProbe.class,List.of()),GenomeProbe.class.getName(),"sleep",controlPid.toString()).start();
        var parentPid=files.newFile("parent.pid").toPath();var childPid=files.newFile("child.pid").toPath();
        try{
            assertThrows(CancellationException.class,()->GenomeProcess.execute(GenomeProbe.class,List.of("fork",parentPid.toString(),childPid.toString()),REGION,()->{if(ready(childPid))throw new CancellationException();},Duration.ofSeconds(15)));
            dead(parentPid);dead(childPid);assertTrue(independent.isAlive());assertEquals(0,GenomeProcess.activeChildren());
        }finally{independent.destroyForcibly();assertTrue(independent.waitFor(5,TimeUnit.SECONDS));}
    }
    @Test public void aDeadlineTerminatesItsExactOwnedWorker() throws Exception {
        var marker=files.newFile("deadline.pid").toPath();
        var failure=assertThrows(IOException.class,()->GenomeProcess.execute(GenomeProbe.class,List.of("sleep",marker.toString()),REGION,()->{},Duration.ofSeconds(2)));
        assertTrue(failure.getMessage(),failure.getMessage().contains("deadline"));dead(marker);assertEquals(0,GenomeProcess.activeChildren());
    }
    @Test public void malformedOutputOversizedStderrAndWrongLocusFailWithoutFallback() throws Exception {
        assertThrows(IOException.class,()->run("noise"));
        assertTrue(assertThrows(IOException.class,()->run("stderr")).getMessage().contains("64 KiB"));
        assertTrue(assertThrows(IOException.class,()->run("wrong")).getMessage().contains("different locus"));
        assertEquals(0,GenomeProcess.activeChildren());
    }
    @Test public void nonzeroExitRetainsItsBoundedDiagnostic() throws Exception {
        var failure=assertThrows(IOException.class,()->run("exit"));
        assertTrue(failure.getMessage(),failure.getMessage().contains("code 7"));
        assertTrue(failure.getMessage(),failure.getMessage().contains("owned decoder failure"));assertEquals(0,GenomeProcess.activeChildren());
    }
    @Test public void twoSlotsBoundActualChildrenAndAQueuedCancellationStartsNoProcess() throws Exception {
        var stop=new java.util.concurrent.atomic.AtomicBoolean();var stopQueued=new java.util.concurrent.atomic.AtomicBoolean();
        var a=files.newFile("slot-a.pid").toPath();var b=files.newFile("slot-b.pid").toPath();var queued=files.newFile("queued.pid").toPath();
        var futures=new java.util.ArrayList<java.util.concurrent.CompletableFuture<GenomeResult>>();
        for(var marker:List.of(a,b))futures.add(java.util.concurrent.CompletableFuture.supplyAsync(()->{
            try{return GenomeProcess.execute(GenomeProbe.class,List.of("sleep",marker.toString()),REGION,()->{if(stop.get())throw new CancellationException();},Duration.ofSeconds(20));}
            catch(IOException error){throw new java.io.UncheckedIOException(error);}
        }));
        java.util.concurrent.CompletableFuture<GenomeResult> third=null;
        try{
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
            while(!ready(a)||!ready(b)){if(System.nanoTime()>deadline)fail("The two owned probes did not start");Thread.sleep(20);}
            assertEquals(2,GenomeProcess.activeChildren());
            var checks=new java.util.concurrent.atomic.AtomicInteger();
            third=java.util.concurrent.CompletableFuture.supplyAsync(()->{
                try{return GenomeProcess.execute(GenomeProbe.class,List.of("sleep",queued.toString()),REGION,()->{checks.incrementAndGet();if(stopQueued.get())throw new CancellationException();},Duration.ofSeconds(15));}
                catch(IOException error){throw new java.io.UncheckedIOException(error);}
            });
            while(checks.get()<2){if(System.nanoTime()>deadline)fail("The third probe did not enter the bounded queue");Thread.sleep(20);}
            assertFalse(ready(queued));assertEquals(2,GenomeProcess.activeChildren());stopQueued.set(true);
            var waiting=third;
            assertThrows(java.util.concurrent.ExecutionException.class,()->waiting.get(5,TimeUnit.SECONDS));
            assertFalse(ready(queued));assertEquals(2,GenomeProcess.activeChildren());
        }finally{
            stopQueued.set(true);stop.set(true);
            if(third!=null)try{third.get(5,TimeUnit.SECONDS);}catch(java.util.concurrent.ExecutionException|CancellationException expected){}
            for(var future:futures)try{future.get(10,TimeUnit.SECONDS);}catch(java.util.concurrent.ExecutionException|CancellationException expected){}
        }
        dead(a);dead(b);assertEquals(0,GenomeProcess.activeChildren());assertNotNull(run("describe"));
    }
}
