package org.openkaryon.karyoforge.biology.variant;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openkaryon.karyoforge.biology.genome.OwnedVariantTestClasspath;
import org.openkaryon.karyoforge.data.preview.IndexedBgzfInput;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

/** Native runtime opening must reclaim abandoned caches without touching live or locked sessions. */
public final class VariantCacheRecoveryTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private Process probe(String... arguments) throws Exception {
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString());
        command.add("-Xmx32m");command.add("-cp");
        command.add(OwnedVariantTestClasspath.build(VariantCacheLifetimeProbe.class,
                List.of(VariantCache.class, VariantHeader.class, IndexedBgzfInput.class)));
        command.add(VariantCacheLifetimeProbe.class.getName());command.addAll(List.of(arguments));
        var builder = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(temp.newFile("probe-" + UUID.randomUUID() + ".log"));
        builder.environment().keySet().removeIf(name -> List.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS",
                "_JAVA_OPTIONS", "CLASSPATH").contains(name.toUpperCase(Locale.ROOT)));
        return builder.start();
    }

    private static VariantCache.Handle receipt(Process process, Path path) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (!Files.isRegularFile(path) && process.isAlive() && System.nanoTime() < deadline) Thread.sleep(20);
        assertTrue("The owned process publishes its complete cache receipt", Files.isRegularFile(path));
        var lines = Files.readAllLines(path);assertEquals(2, lines.size());
        return new VariantCache.Handle(Path.of(lines.getFirst()), lines.get(1));
    }

    private static void stop(Process process) throws Exception {
        if (process.isAlive()) process.destroyForcibly();
        assertTrue("The exact owned probe process exits", process.waitFor(10, TimeUnit.SECONDS));
    }

    private static void old(VariantCache.Handle handle) throws Exception {
        Files.setLastModifiedTime(handle.directory().resolve(".owner"),
                FileTime.from(Instant.now().minus(Duration.ofDays(2))));
    }

    private Path source() throws Exception {
        Path source = temp.newFile("source-" + UUID.randomUUID() + ".vcf").toPath();
        Files.write(source, VariantStoreTest.fixture());return source;
    }

    private static void openAndClose(Path source, Path root) throws Exception {
        var session = VariantRuntime.open(source, root, VariantStoreTest.LIMITS,
                Duration.ofSeconds(30), (fraction, rows) -> {}, () -> {});
        try {assertEquals(4, session.summary().rows());}
        finally {session.close();session.disposal().toCompletableFuture().get(10, TimeUnit.SECONDS);}
    }

    @Test public void nativeOpeningKeepsAnOldLiveCreatorAndReclaimsItAfterAbruptExit() throws Exception {
        Path root = temp.newFolder("creator-cache").toPath(), source = source();
        byte[] original = Files.readAllBytes(source);
        Path foreign = root.resolve("ordinary-user-folder");Files.createDirectory(foreign);
        Files.writeString(foreign.resolve("keep.txt"), "retain");
        Path receipt = temp.getRoot().toPath().resolve("live-creator.receipt");
        Process creator = probe("creator", root.toString(), receipt.toString());
        try {
            var handle = receipt(creator, receipt);
            old(handle);
            // The creator is alive without holding an operation lock between worker requests.
            try (var lease = VariantCache.acquire(handle)) {assertEquals(handle, lease.handle());}
            assertTrue(creator.isAlive());
            openAndClose(source, root);
            assertTrue("The creator fixture remains alive between operations", creator.isAlive());
            assertTrue("A live IDE creator protects its old cache between operations", Files.isDirectory(handle.directory()));
            stop(creator);
            openAndClose(source, root);
            assertFalse("Native runtime opening sweeps the old cache after its actual creator exits", Files.exists(handle.directory()));
            assertEquals("retain", Files.readString(foreign.resolve("keep.txt")));
            assertArrayEquals(original, Files.readAllBytes(source));
        } finally {stop(creator);}
    }

    @Test public void nativeOpeningPreservesADeadCreatorsCacheWhileASeparateWorkerHoldsItsLock() throws Exception {
        Path root = temp.newFolder("worker-cache").toPath(), source = source();
        Path created = temp.getRoot().toPath().resolve("created.receipt");
        Process creator = probe("create", root.toString(), created.toString());
        VariantCache.Handle handle;
        try {
            handle = receipt(creator, created);
            assertTrue(creator.waitFor(10, TimeUnit.SECONDS));assertEquals(0, creator.exitValue());
        } finally {stop(creator);}
        old(handle);
        Path locked = temp.getRoot().toPath().resolve("locked.receipt");
        Process worker = probe("lease", handle.directory().toString(), handle.token(), locked.toString());
        try {
            assertEquals(handle, receipt(worker, locked));
            openAndClose(source, root);
            assertTrue("An independent worker lock protects the dead creator's cache", Files.isDirectory(handle.directory()));
            stop(worker); // Real process termination must release the operating-system lock.
            openAndClose(source, root);
            assertFalse("The next native open reclaims only the abandoned unlocked cache", Files.exists(handle.directory()));
        } finally {stop(worker);}
    }
}
