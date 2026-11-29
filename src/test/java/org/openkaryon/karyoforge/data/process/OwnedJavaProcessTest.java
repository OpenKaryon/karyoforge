package org.openkaryon.karyoforge.data.process;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

public final class OwnedJavaProcessTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private static boolean ready(Path path) {try{return Files.size(path)>0;}catch(IOException absent){return false;}}
    private static void dead(Path path) throws Exception {if(ready(path))assertFalse(ProcessHandle.of(Long.parseLong(Files.readString(path))).map(ProcessHandle::isAlive).orElse(false));}
    private String execute(OwnedJavaProcess.Profile profile,List<String> args,OwnedJavaProcess.Writer input,Runnable cancellation,Duration timeout) throws IOException {return OwnedJavaProcess.execute(OwnedJavaProbe.class,args,List.of(),profile,timeout,input,stream->new String(stream.readAllBytes(),StandardCharsets.UTF_8),cancellation);}
    @Test public void stdinLiteralArgumentsAndBothConfiguredProfilesReachTheActualCappedChild() throws Exception {
        for(var profile:OwnedJavaProcess.Profile.values()) {
            String result=execute(profile,List.of("describe","two words","","literal;$()"),output->output.write("input\nwith tabs\t;$()".getBytes(StandardCharsets.UTF_8)),()->{},Duration.ofSeconds(15));
            long heap=Long.parseLong(result.substring(5,result.indexOf(';')));assertTrue(result,heap>0&&heap<=192L*1024*1024);assertTrue(result.contains("stdin=input\nwith tabs\t;$()"));assertTrue(result.contains("args=two words||literal;$()"));assertTrue(result.contains("-Xmx192m"));assertEquals(profile==OwnedJavaProcess.Profile.GENOMIC,result.contains("-XX:TieredStopAtLevel=1"));
        }
        assertEquals(0,OwnedJavaProcess.activeChildren());
    }
    @Test public void inheritedJavaOptionsAreRemovedInARealNestedVariantLaunch() throws Exception {
        var builder=new ProcessBuilder(OwnedJavaProbe.java(),"-Xmx32m","-cp",OwnedClasspath.build(OwnedJavaProbe.class,List.of()),OwnedJavaProbe.class.getName(),"parent").redirectErrorStream(false);builder.environment().put("JAVA_TOOL_OPTIONS","-Dorg.openkaryon.ambient=unexpected");builder.environment().put("CLASSPATH","unrelated");var process=builder.start();
        try {String result=new String(process.getInputStream().readAllBytes(),StandardCharsets.UTF_8);assertTrue(process.waitFor(25,TimeUnit.SECONDS));String errors=new String(process.getErrorStream().readAllBytes(),StandardCharsets.UTF_8);assertEquals(errors,0,process.exitValue());assertTrue(result,result.contains("ambient=null"));assertTrue(result,result.contains("stdin=literal;$()"));}
        finally {if(process.isAlive())process.destroyForcibly();process.waitFor(5,TimeUnit.SECONDS);}
    }
    @Test public void aBlockedStdinWriterCannotPreventItsOwnedWorkerDeadline() throws Exception {
        Path marker=temp.newFile().toPath();long start=System.nanoTime();var failure=assertThrows(IOException.class,()->execute(OwnedJavaProcess.Profile.VARIANT,List.of("sleep",marker.toString()),output->{byte[] bytes=new byte[64*1024];for(int index=0;index<64;index++)output.write(bytes);},()->{},Duration.ofSeconds(2)));
        assertTrue(failure.getMessage(),failure.getMessage().contains("deadline"));assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()-start)<10);dead(marker);assertEquals(0,OwnedJavaProcess.activeChildren());
    }
    @Test public void finalResponseWaitingRemainsCancellableAfterTheWorkerHasExited() throws Exception {
        var entered=new AtomicBoolean();var release=new AtomicBoolean();
        try {
            assertThrows(CancellationException.class,()->OwnedJavaProcess.execute(OwnedJavaProbe.class,List.of("describe"),List.of(),OwnedJavaProcess.Profile.VARIANT,Duration.ofSeconds(15),output->{},input->{input.readAllBytes();entered.set(true);while(!release.get())java.util.concurrent.locks.LockSupport.parkNanos(1000000);return "ignored";},()->{if(entered.get())throw new CancellationException();}));
        } finally {release.set(true);}
        assertTrue(entered.get());assertEquals(0,OwnedJavaProcess.activeChildren());
    }
    @Test public void genomicAndVariantOperationsShareTheSameTwoSlotsAndQueuedCancellationStartsNothing() throws Exception {
        var stop=new AtomicBoolean();var cancelQueued=new AtomicBoolean();var futures=new java.util.ArrayList<CompletableFuture<String>>();Path a=temp.newFile().toPath(),b=temp.newFile().toPath(),queued=temp.newFile().toPath();int index=0;
        try {
            for(var profile:OwnedJavaProcess.Profile.values()){Path marker=index++==0?a:b;futures.add(CompletableFuture.supplyAsync(()->{try{return execute(profile,List.of("sleep",marker.toString()),output->{},()->{if(stop.get())throw new CancellationException();},Duration.ofSeconds(20));}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}}));}
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);while((!ready(a)||!ready(b))&&System.nanoTime()<deadline)Thread.sleep(10);assertTrue(ready(a)&&ready(b));assertEquals(2,OwnedJavaProcess.activeChildren());
            var third=CompletableFuture.runAsync(()->assertThrows(CancellationException.class,()->execute(OwnedJavaProcess.Profile.VARIANT,List.of("sleep",queued.toString()),output->{},()->{if(cancelQueued.get())throw new CancellationException();},Duration.ofSeconds(10))));cancelQueued.set(true);third.get(5,TimeUnit.SECONDS);assertFalse(ready(queued));
        } finally {stop.set(true);for(var future:futures)try{future.get(10,TimeUnit.SECONDS);}catch(java.util.concurrent.ExecutionException|CancellationException expected){}}
        dead(a);dead(b);assertEquals(0,OwnedJavaProcess.activeChildren());
    }
}
