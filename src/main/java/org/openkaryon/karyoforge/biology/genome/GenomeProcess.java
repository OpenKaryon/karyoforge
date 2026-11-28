package org.openkaryon.karyoforge.biology.genome;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/** Every explicit query owns a current-Java child; no helper starts merely by opening an editor. */
final class GenomeProcess {
    private static final System.Logger LOG = System.getLogger(GenomeProcess.class.getName());
    private static final Semaphore SLOTS = new Semaphore(2, true);
    private static final AtomicInteger ACTIVE = new AtomicInteger();
    private static final int MAX_STDERR = 64 * 1024;
    private record Read<T>(CompletableFuture<T> value, Thread thread) {}
    private GenomeProcess() {}
    static int activeChildren() { return ACTIVE.get(); }

    static GenomeResult query(Path source, GenomeRegion region, Runnable cancellation) throws IOException {
        return query(source, region, null, cancellation);
    }
    static GenomeResult query(Path source, GenomeRegion region, Path reference, Runnable cancellation) throws IOException {
        cancellation.run();
        var before = GenomeFiles.snapshot(source);
        var indexes = new LinkedHashMap<Path, GenomeFiles.Snapshot>();
        for (var index : GenomeFiles.indexes(source)) indexes.put(index, GenomeFiles.snapshot(index));
        var kind = GenomeSourceKind.detect(source.getFileName().toString());
        var arguments = new ArrayList<>(List.of(source.toAbsolutePath().toString(), region.toString()));
        if (kind == GenomeSourceKind.CRAM) {
            if (reference == null) throw new IOException("CRAM requires an explicitly selected local FASTA reference and its .fai index.");
            reference = reference.toAbsolutePath().normalize();
            indexes.put(reference, GenomeFiles.snapshot(reference));
            Path fai = GenomeFiles.fastaIndex(reference);indexes.put(fai, GenomeFiles.snapshot(fai));
            if (org.openkaryon.karyoforge.data.preview.PreviewFiles.compressed(reference.getFileName().toString())) {
                Path gzi = GenomeFiles.gziIndex(reference);indexes.put(gzi, GenomeFiles.snapshot(gzi));
            }
            arguments.add(reference.toString());
        } else if (reference != null) throw new IOException("An explicit FASTA reference is supported only for CRAM queries.");
        List<Class<?>> dependencies = switch (kind) {
            case BCF -> List.of(htsjdk.variant.bcf2.BCF2Codec.class);
            case VCF_PLAIN -> List.of(htsjdk.samtools.SamReaderFactory.class);
            case BAM, CRAM -> List.of(htsjdk.samtools.SamReaderFactory.class,
                    org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream.class,
                    org.apache.commons.io.IOUtils.class, org.apache.commons.lang3.ArrayUtils.class,
                    org.tukaani.xz.XZInputStream.class);
            default -> List.of();
        };
        var result = execute(GenomeWorker.class, arguments, region, cancellation, Duration.ofSeconds(30), dependencies);
        GenomeFiles.unchanged(source, before);
        for (var entry : indexes.entrySet()) GenomeFiles.unchanged(entry.getKey(), entry.getValue());
        return result;
    }

    static GenomeResult execute(Class<?> main, List<String> args, GenomeRegion expected, Runnable cancellation, Duration timeout) throws IOException {
        return execute(main, args, expected, cancellation, timeout, List.of());
    }
    private static GenomeResult execute(Class<?> main, List<String> args, GenomeRegion expected, Runnable cancellation, Duration timeout, List<Class<?>> dependencies) throws IOException {
        if (timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofMinutes(5)) > 0) throw new IllegalArgumentException("Invalid local decoder deadline.");
        long started = System.nanoTime(), deadline = started + timeout.toNanos();
        LOG.log(System.Logger.Level.INFO, "Preparing owned genomic decoder; active workers: {0}", ACTIVE.get());
        boolean slot = false, counted = false;
        Process process = null;
        Read<GenomeResult> response = null;
        Read<String> errors = null;
        var descendants = new LinkedHashMap<Long, ProcessHandle>();
        try {
            cancellation.run();
            while (!(slot = SLOTS.tryAcquire(50, TimeUnit.MILLISECONDS))) { cancellation.run(); expired(deadline); }
            cancellation.run(); expired(deadline);
            String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
            Path java = Path.of(System.getProperty("java.home"), "bin", executable);
            if (!Files.isRegularFile(java)) throw new IOException("The current IDE Java runtime is unavailable; no alternate runtime is used.");
            LOG.log(System.Logger.Level.INFO, "Resolving owned genomic decoder code after {0} ms", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            String classpath = GenomeClasspath.build(main, dependencies);
            LOG.log(System.Logger.Level.INFO, "Owned genomic decoder code ready after {0} ms: {1}", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), classpath);
            var command = new ArrayList<>(List.of(java.toString(), "-Xms16m", "-Xmx192m", "-Xss512k", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-XX:MaxMetaspaceSize=64m", "-XX:MaxDirectMemorySize=32m", "-XX:ReservedCodeCacheSize=32m",
                    "-cp", classpath, main.getName()));
            command.addAll(args);
            var builder = new ProcessBuilder(command);
            builder.environment().keySet().removeIf(GenomeProcess::ambientJava);
            LOG.log(System.Logger.Level.INFO, "Starting owned genomic decoder: {0}", java);
            process = builder.start();
            LOG.log(System.Logger.Level.INFO, "Owned genomic decoder pid {0} started after {1} ms", process.pid(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            ACTIVE.incrementAndGet(); counted = true;
            process.getOutputStream().close();
            var owned = process;
            response = read(() -> GenomeWire.read(owned.getInputStream()));
            errors = read(() -> stderr(owned.getErrorStream()));
            while (true) {
                cancellation.run(); expired(deadline);
                observe(owned, descendants);
                boolean exited = owned.waitFor(50, TimeUnit.MILLISECONDS);
                if (exited) break;
                failed(response); failed(errors);
            }
            LOG.log(System.Logger.Level.INFO, "Owned genomic decoder pid {0} exited after {1} ms", owned.pid(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            String stderr = get(errors, deadline);
            if (owned.exitValue() != 0) throw new IOException("The owned genomic decoder exited with code " + owned.exitValue() + (stderr.isBlank() ? "." : ": " + stderr));
            var result = get(response, deadline);
            if (!result.region().equals(expected)) throw new IOException("The local decoder returned a different locus.");
            cancellation.run();
            return result;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); throw new IOException("The owned genomic query was interrupted.", interrupted);
        } finally {
            try {
                if (process != null) terminate(process, descendants);
            } finally {
                if (counted) ACTIVE.decrementAndGet();
                if (slot) SLOTS.release();
                finish(response); finish(errors);
            }
        }
    }
    private static boolean ambientJava(String name) {
        return name.equalsIgnoreCase("JAVA_TOOL_OPTIONS") || name.equalsIgnoreCase("JDK_JAVA_OPTIONS") || name.equalsIgnoreCase("_JAVA_OPTIONS") || name.equalsIgnoreCase("CLASSPATH");
    }
    private static void expired(long deadline) throws IOException {
        if (System.nanoTime() >= deadline) throw new IOException("The local genomic decoder reached its bounded query deadline. Narrow the locus or retry after active queries finish.");
    }
    private static <T> Read<T> read(Callable<T> action) {
        var value = new CompletableFuture<T>();
        var thread = Thread.ofVirtual().name("karyoforge-genomic-response").start(() -> {
            try { value.complete(action.call()); } catch (Throwable failure) { value.completeExceptionally(failure); }
        });
        return new Read<>(value, thread);
    }
    private static <T> T get(Read<T> read, long deadline) throws IOException, InterruptedException {
        try { return read.value().get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS); }
        catch (TimeoutException expired) { throw new IOException("The owned genomic decoder response exceeded its deadline.", expired); }
        catch (ExecutionException failure) {
            if (failure.getCause() instanceof IOException io) throw io;
            throw new IOException("The owned genomic decoder response failed.", failure.getCause());
        }
    }
    private static void failed(Read<?> read) throws IOException, InterruptedException {
        if (read.value().isCompletedExceptionally()) get(read, System.nanoTime() + TimeUnit.SECONDS.toNanos(1));
    }
    private static String stderr(InputStream stream) throws IOException {
        try (stream) {
            var bytes = new ByteArrayOutputStream(); byte[] buffer = new byte[4096]; int count;
            while ((count = stream.read(buffer)) >= 0) {
                if (count > MAX_STDERR - bytes.size()) throw new IOException("The owned decoder stderr exceeded 64 KiB.");
                bytes.write(buffer, 0, count);
            }
            return bytes.toString(StandardCharsets.UTF_8).strip();
        }
    }
    private static void observe(Process process, Map<Long, ProcessHandle> children) { process.descendants().forEach(child -> children.putIfAbsent(child.pid(), child)); }
    private static void terminate(Process process, Map<Long, ProcessHandle> children) throws IOException {
        observe(process, children);
        var observed = List.copyOf(children.values());
        for (var child : observed) if (child.isAlive()) child.destroyForcibly();
        if (process.isAlive()) process.destroyForcibly();
        boolean interrupted = Thread.interrupted();
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS)) throw new IOException("The owned genomic decoder did not terminate.");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            for (var child : observed) try { child.onExit().get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS); }
            catch (ExecutionException | TimeoutException failure) { throw new IOException("An owned decoder descendant did not terminate.", failure); }
        } catch (InterruptedException failure) { interrupted = true; throw new IOException("Interrupted while closing the owned decoder.", failure); }
        finally {
            try { process.getInputStream().close(); process.getErrorStream().close(); }
            finally { if (interrupted) Thread.currentThread().interrupt(); }
        }
    }
    private static void finish(Read<?> read) {
        if (read == null) return;
        read.value().cancel(true); read.thread().interrupt();
    }
}
