package org.openkaryon.karyoforge.remote;

import com.intellij.execution.ExecutionException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public final class RemoteRequestProcess {
    private static final int LIMIT = 2 * 1024 * 1024;
    private RemoteRequestProcess() {}

    public record Output(byte[] data, long bytes) {
        public Output { data = data.clone(); }
        @Override public byte[] data() { return data.clone(); }
        public String text() { return new String(data, StandardCharsets.UTF_8); }
        public boolean truncated() { return bytes > LIMIT; }
    }
    public record Result(int exitCode, boolean timedOut, boolean inputComplete, long pid, Output stdout, Output stderr) {
        public void requireSuccess(String operation) throws ExecutionException {
            if (timedOut || !inputComplete || exitCode != 0) {
                throw new ExecutionException(operation + " failed (exit " + exitCode + "): " + safe(stderr.text()));
            }
        }
    }

    public static Result capture(SshRequest request, Duration timeout) throws ExecutionException {
        if (timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofMinutes(2)) > 0) {
            throw new IllegalArgumentException("Choose a positive request deadline of at most two minutes.");
        }
        Process process = request.command().createProcess();
        var out = read(process.getInputStream());
        var err = read(process.getErrorStream());
        var input = write(process, request.input());
        boolean interrupted = false;
        try {
            boolean finished = process.waitFor(timeout.toNanos(), TimeUnit.NANOSECONDS);
            if (!finished && !terminate(process)) throw new IOException("The owned SSH request did not exit after termination.");
            boolean sent;
            try { input.get(1, TimeUnit.SECONDS); sent = true; }
            catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failure) { sent = false; }
            return new Result(process.exitValue(), !finished, sent, process.pid(),
                    out.get(1, TimeUnit.SECONDS), err.get(1, TimeUnit.SECONDS));
        } catch (InterruptedException failure) {
            interrupted = true;
            terminateQuietly(process);
            throw new ExecutionException("The SSH request was interrupted; its remote state is unknown.", failure);
        } catch (Exception failure) {
            terminateQuietly(process);
            throw new ExecutionException("Cannot complete the SSH request: " + safe(failure.getMessage()), failure);
        } finally {
            closeAsync(process);
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    static CompletableFuture<Void> write(Process process, String script) {
        var result = new CompletableFuture<Void>();
        Thread.ofVirtual().name("KaryoForge SSH input").start(() -> {
            try (var stream = process.getOutputStream()) {
                stream.write(script.getBytes(StandardCharsets.UTF_8));
            } catch (Exception failure) { result.completeExceptionally(failure); return; }
            result.complete(null);
        });
        return result;
    }

    private static CompletableFuture<Output> read(InputStream stream) {
        var result = new CompletableFuture<Output>();
        Thread.ofVirtual().name("KaryoForge bounded SSH output").start(() -> {
            try (stream) {
                var bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                long total = 0;
                int count;
                while ((count = stream.read(buffer)) >= 0) {
                    total += count;
                    int keep = Math.min(count, LIMIT - bytes.size());
                    if (keep > 0) bytes.write(buffer, 0, keep);
                }
                result.complete(new Output(bytes.toByteArray(), total));
            } catch (Exception failure) { result.completeExceptionally(failure); }
        });
        return result;
    }

    static boolean terminate(Process process) throws InterruptedException {
        if (!process.isAlive()) return true;
        var children = process.descendants().toList();
        children.forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        return process.waitFor(2, TimeUnit.SECONDS);
    }

    private static void terminateQuietly(Process process) {
        try { terminate(process); }
        catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }

    static void closeAsync(Process process) {
        Thread.ofVirtual().name("KaryoForge SSH pipe closure").start(() -> {
            try { process.getInputStream().close(); } catch (IOException ignored) {}
            try { process.getErrorStream().close(); } catch (IOException ignored) {}
            try { process.getOutputStream().close(); } catch (IOException ignored) {}
        });
    }

    public static String safe(String text) {
        String value = text == null ? "" : text;
        value = value.replaceAll("(?i)([?&](?:token|access_token|auth|key|api_key|apikey|password)=)[^&\\s\\\"'<>]*", "$1[redacted]");
        value = value.replaceAll("(?i)((?:Authorization|Cookie|Set-Cookie)\\s*[:=]\\s*)[^\\r\\n]+", "$1[redacted]");
        value = value.replaceAll("([A-Za-z][A-Za-z0-9+.-]*://)[^/\\s@]+@", "$1[redacted]@");
        value = value.replaceAll("(?i)((?:token|access[_-]?token|password|secret|api[_-]?key)[\\\"']?\\s*[:=]\\s*)(?:\\\"[^\\\"]*\\\"|'[^']*'|[^\\s,;]+)", "$1[redacted]");
        String printable = value.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "");
        return printable.substring(0, Math.min(4096, printable.length()));
    }
}
