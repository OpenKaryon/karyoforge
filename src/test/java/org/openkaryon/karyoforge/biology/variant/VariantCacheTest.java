package org.openkaryon.karyoforge.biology.variant;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public final class VariantCacheTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    static void child(String... args) throws Exception {
        var command=new java.util.ArrayList<String>();command.add(Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString());command.add("-Xmx32m");command.add("-cp");
        command.add(org.openkaryon.karyoforge.biology.genome.OwnedVariantTestClasspath.build(VariantCacheProbe.class,List.of(VariantCache.class,VariantHeader.class,org.openkaryon.karyoforge.data.preview.IndexedBgzfInput.class)));command.add(VariantCacheProbe.class.getName());command.addAll(List.of(args));var builder=new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().keySet().removeIf(name->List.of("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS","CLASSPATH").contains(name.toUpperCase(java.util.Locale.ROOT)));
        var process=builder.start();try{assertTrue("Owned cache probe reached its deadline",process.waitFor(30,TimeUnit.SECONDS));String output=new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);assertEquals(output,0,process.exitValue());}finally{if(process.isAlive()){process.destroyForcibly();assertTrue(process.waitFor(5,TimeUnit.SECONDS));}}
    }
    @Test public void tokensAndOperationLocksKeepAnotherCallerOutOfAnActiveCache() throws Exception {
        Path root=temp.newFolder().toPath();var handle=VariantCache.create(root);
        assertThrows(IOException.class,()->VariantCache.acquire(new VariantCache.Handle(handle.directory(),UUID.randomUUID().toString())));
        try(var lease=VariantCache.acquire(handle)){assertThrows(IOException.class,()->VariantCache.acquire(handle));child("busy",handle.directory().toString(),handle.token());assertThrows(IOException.class,()->lease.path("../foreign"));lease.delete();}
        assertFalse(Files.exists(handle.directory()));
    }
    @Test public void unknownFilesAndDirectoriesAreValidatedBeforeAnyOwnedFileIsDeleted() throws Exception {
        var handle=VariantCache.create(temp.newFolder().toPath());Path foreign=handle.directory().resolve("user-note.txt");Files.writeString(foreign,"keep");
        try(var lease=VariantCache.acquire(handle)){assertThrows(IOException.class,lease::delete);assertTrue(Files.exists(handle.directory().resolve(".owner")));assertEquals("keep",Files.readString(foreign));}
        Files.delete(foreign);try(var lease=VariantCache.acquire(handle)){lease.delete();}
    }
    @Test public void oldCachesFromALiveCreatorRemainProtectedBetweenWorkerOperations() throws Exception {
        Path root=temp.newFolder().toPath();var handle=VariantCache.create(root);Files.setLastModifiedTime(handle.directory().resolve(".owner"),FileTime.from(Instant.now().minus(Duration.ofDays(2))));
        assertEquals(0,VariantCache.sweep(root,Duration.ofDays(1),()->{}));assertTrue(Files.exists(handle.directory()));try(var lease=VariantCache.acquire(handle)){lease.delete();}
    }
    @Test public void onlyOldMarkedCachesWithAnActuallyExitedCreatorAreSwept() throws Exception {
        Path root=temp.newFolder().toPath(),receipt=temp.newFolder().toPath().resolve("receipt");child("create",root.toString(),receipt.toString());var lines=Files.readAllLines(receipt);Path owned=Path.of(lines.get(0));Files.setLastModifiedTime(owned.resolve(".owner"),FileTime.from(Instant.now().minus(Duration.ofDays(2))));
        Path foreign=root.resolve("variants-"+UUID.randomUUID());Files.createDirectory(foreign);Files.writeString(foreign.resolve("valuable"),"retain");Path plain=root.resolve("ordinary");Files.createDirectory(plain);Files.writeString(plain.resolve("valuable"),"retain");
        assertEquals(1,VariantCache.sweep(root,Duration.ofDays(1),()->{}));assertFalse(Files.exists(owned));assertEquals("retain",Files.readString(foreign.resolve("valuable")));assertEquals("retain",Files.readString(plain.resolve("valuable")));
    }
    @Test public void sweepChecksCancellationAndRefusesShortRetentionPeriods() throws Exception {
        Path root=temp.newFolder().toPath();var handle=VariantCache.create(root);assertThrows(IllegalArgumentException.class,()->VariantCache.sweep(root,Duration.ofHours(1),()->{}));
        assertThrows(java.util.concurrent.CancellationException.class,()->VariantCache.sweep(root,Duration.ofDays(1),()->{throw new java.util.concurrent.CancellationException();}));try(var lease=VariantCache.acquire(handle)){lease.delete();}
    }
}
