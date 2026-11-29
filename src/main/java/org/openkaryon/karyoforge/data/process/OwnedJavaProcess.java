package org.openkaryon.karyoforge.data.process;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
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

/** Current-Java children share two slots, hard memory caps and exact owned-process cleanup. */
public final class OwnedJavaProcess {
    public enum Profile { GENOMIC, VARIANT }
    @FunctionalInterface public interface Writer {void write(OutputStream output) throws IOException;}
    @FunctionalInterface public interface Reader<T> {T read(InputStream input) throws IOException;}
    private record Read<T>(CompletableFuture<T> value, Thread thread) {}
    private static final Semaphore SLOTS = new Semaphore(2, true);
    private static final AtomicInteger[] ACTIVE = {new AtomicInteger(), new AtomicInteger()};
    private static final System.Logger LOG = System.getLogger(OwnedJavaProcess.class.getName());
    private OwnedJavaProcess() {}
    public static int activeChildren(Profile profile) {return ACTIVE[profile.ordinal()].get();}
    public static int activeChildren() {return ACTIVE[0].get() + ACTIVE[1].get();}
    public static <T> T execute(Class<?> main, List<String> args, List<Class<?>> dependencies, Profile profile,
                                Duration timeout, Writer writer, Reader<T> decoder, Runnable cancellation) throws IOException {
        if (timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofMinutes(15)) > 0) throw new IllegalArgumentException("Invalid owned Java deadline.");
        String kind = profile.name().toLowerCase(java.util.Locale.ROOT);long started = System.nanoTime(), deadline = started + timeout.toNanos();boolean slot = false, counted = false;
        Process process = null;Read<T> response = null;Read<String> errors = null;Read<Void> request = null;var descendants = new LinkedHashMap<Long, ProcessHandle>();
        try {
            cancellation.run();while (!(slot = SLOTS.tryAcquire(50, TimeUnit.MILLISECONDS))) {cancellation.run();expired(deadline, kind);}
            cancellation.run();expired(deadline, kind);String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";Path java = Path.of(System.getProperty("java.home"), "bin", executable);
            if (!Files.isRegularFile(java)) throw new IOException("The current IDE Java runtime is unavailable; no alternate runtime is used.");
            String classpath = OwnedClasspath.build(main, dependencies);LOG.log(System.Logger.Level.INFO, "Owned {0} decoder code ready after {1} ms: {2}", kind, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), classpath);
            var command = new ArrayList<>(List.of(java.toString(), "-Xms16m", "-Xmx192m", "-Xss512k", "-XX:+UseSerialGC", "-XX:MaxMetaspaceSize=64m", "-XX:MaxDirectMemorySize=32m", "-XX:ReservedCodeCacheSize=32m"));
            if (profile == Profile.GENOMIC) command.add("-XX:TieredStopAtLevel=1");command.addAll(List.of("-cp", classpath, main.getName()));command.addAll(args);
            var builder = new ProcessBuilder(command);builder.environment().keySet().removeIf(OwnedJavaProcess::ambientJava);process = builder.start();ACTIVE[profile.ordinal()].incrementAndGet();counted = true;
            var owned = process;LOG.log(System.Logger.Level.INFO, "Owned {0} decoder pid {1} started after {2} ms", kind, owned.pid(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            response = read(() -> decoder.read(owned.getInputStream()), kind);errors = read(() -> stderr(owned.getErrorStream()), kind);
            request = read(() -> {try (var output = owned.getOutputStream()) {writer.write(output);}return null;}, kind);
            while (true) {
                cancellation.run();expired(deadline, kind);observe(owned, descendants);if (owned.waitFor(50, TimeUnit.MILLISECONDS)) break;failed(response);failed(errors);failed(request);
            }
            String stderr = get(errors, deadline, cancellation);if (owned.exitValue() != 0) throw new IOException("The owned " + kind + " decoder exited with code " + owned.exitValue() + (stderr.isBlank() ? "." : ": " + stderr));
            get(request, deadline, cancellation);T result = get(response, deadline, cancellation);cancellation.run();return result;
        } catch (InterruptedException interrupted) {Thread.currentThread().interrupt();throw new IOException("The owned Java operation was interrupted.", interrupted);}
        finally {
            try {if (process != null) terminate(process, descendants);}
            finally {if (counted) ACTIVE[profile.ordinal()].decrementAndGet();if (slot) SLOTS.release();finish(request);finish(response);finish(errors);}
        }
    }
    private static boolean ambientJava(String name) {return List.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH").contains(name.toUpperCase(java.util.Locale.ROOT));}
    private static void expired(long deadline, String kind) throws IOException {if (System.nanoTime() >= deadline) throw new IOException("The local " + kind + " decoder reached its bounded query deadline.");}
    private static <T> Read<T> read(Callable<T> action, String kind) {
        var value = new CompletableFuture<T>();var thread = Thread.ofVirtual().name("karyoforge-" + kind + "-io").start(() -> {try {value.complete(action.call());}catch (Throwable failure) {value.completeExceptionally(failure);}});return new Read<>(value, thread);
    }
    private static <T> T get(Read<T> read, long deadline, Runnable cancellation) throws IOException, InterruptedException {
        while (true) {
            cancellation.run();long remaining = deadline - System.nanoTime();if (remaining <= 0) throw new IOException("The owned Java response exceeded its deadline.");
            try {return read.value().get(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(50)), TimeUnit.NANOSECONDS);}catch (TimeoutException pending) { /* Keep final-pipe waiting cancellable. */ }
            catch (ExecutionException failure) {if (failure.getCause() instanceof IOException io) throw io;if (failure.getCause() instanceof java.util.concurrent.CancellationException cancelled) throw cancelled;throw new IOException("The owned Java operation failed.", failure.getCause());}
        }
    }
    private static void failed(Read<?> read) throws IOException, InterruptedException {if (read.value().isCompletedExceptionally()) get(read, System.nanoTime() + TimeUnit.SECONDS.toNanos(1), () -> {});}
    private static String stderr(InputStream input) throws IOException {
        try (input) {var bytes = new ByteArrayOutputStream();byte[] buffer = new byte[4096];int count;while ((count = input.read(buffer)) >= 0) {if (count > 64 * 1024 - bytes.size()) throw new IOException("The owned decoder stderr exceeded 64 KiB.");bytes.write(buffer, 0, count);}return bytes.toString(StandardCharsets.UTF_8).strip();}
    }
    private static void observe(Process process, Map<Long, ProcessHandle> descendants) {process.descendants().forEach(child -> descendants.putIfAbsent(child.pid(), child));}
    private static void terminate(Process process, Map<Long, ProcessHandle> descendants) throws IOException {
        observe(process, descendants);var children = List.copyOf(descendants.values());for (var child : children) if (child.isAlive()) child.destroyForcibly();if (process.isAlive()) process.destroyForcibly();boolean interrupted = Thread.interrupted();
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS)) throw new IOException("The owned Java process did not terminate.");long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            for (var child : children) try {child.onExit().get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);}catch (ExecutionException | TimeoutException failure) {throw new IOException("An owned Java descendant did not terminate.", failure);}
        } catch (InterruptedException failure) {interrupted = true;throw new IOException("Interrupted while closing the owned Java process.", failure);}
        finally {try {process.getInputStream().close();process.getErrorStream().close();process.getOutputStream().close();}finally {if (interrupted) Thread.currentThread().interrupt();}}
    }
    private static void finish(Read<?> read) {if (read == null) return;read.value().cancel(true);read.thread().interrupt();}
}
