package org.openkaryon.karyoforge.remote;

import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessOutputTypes;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ManagedSshProcessHandler extends ProcessHandler {
    public static final Key<String> EXECUTION_ID = Key.create("org.openkaryon.karyoforge.ssh.execution");
    public static final Key<String> RECEIPT = Key.create("org.openkaryon.karyoforge.ssh.receipt");
    public static final Key<Long> TRANSPORT_PID = Key.create("org.openkaryon.karyoforge.ssh.transport.pid");
    public static final Key<CompletableFuture<Boolean>> REMOTE_CLEANUP = Key.create("org.openkaryon.karyoforge.ssh.cleanup");
    private final SshExecutionPlan plan;
    private final Object launchLock = new Object();
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final AtomicBoolean cleanupStarted = new AtomicBoolean();
    private final CompletableFuture<Boolean> remoteCleanup = new CompletableFuture<>();
    private volatile boolean launching;
    private volatile Process process;

    public ManagedSshProcessHandler(SshExecutionPlan plan) {
        this.plan = plan;
        putUserData(EXECUTION_ID, plan.id());
        putUserData(RECEIPT, plan.receipt());
        putUserData(REMOTE_CLEANUP, remoteCleanup);
    }

    public static ManagedSshProcessHandler create(Project project, SshExecutionPlan plan) {
        var handler = new ManagedSshProcessHandler(plan);
        RemoteProcessLifetime.getInstance(project).own(handler, handler::requestCancellation);
        return handler;
    }

    @Override public void startNotify() {
        super.startNotify();
        if (started.compareAndSet(false, true)) Thread.ofVirtual().name("KaryoForge managed SSH execution").start(this::run);
    }

    private void run() {
        int exit = 1;
        boolean interrupted = false;
        try {
            synchronized (launchLock) {
                if (cancelled.get()) { remoteCleanup.complete(true); exit = 130; return; }
                launching = true;
            }
            text("SSH execution " + plan.id() + "\nRemote receipt: " + plan.receipt() + "\n", false);
            Process active = plan.startRequest().command().createProcess();
            process = active;
            putUserData(TRANSPORT_PID, active.pid());
            var stdout = stream(active.getInputStream(), false);
            var stderr = stream(active.getErrorStream(), true);
            CompletableFuture<Void> input;
            if (cancelled.get()) {
                beginCleanup();
                closeWhenCleanupFinishes(active);
                input = RemoteRequestProcess.write(active, "");
            } else {
                input = RemoteRequestProcess.write(active, plan.script());
            }
            exit = active.waitFor();
            input.get(2, TimeUnit.SECONDS);
            stdout.get(2, TimeUnit.SECONDS);
            stderr.get(2, TimeUnit.SECONDS);
            if (cancelled.get()) {
                beginCleanup();
                exit = awaitCleanup() ? 130 : 1;
            } else {
                var status = RemoteRequestProcess.capture(plan.statusRequest(), Duration.ofSeconds(20));
                status.requireSuccess("SSH completion verification");
                String expected = "KARYOFORGE_EXIT " + plan.id() + " " + exit;
                if (!lastLine(status.stdout().text()).equals(expected)) {
                    throw new IllegalStateException("The remote exit receipt does not match this SSH execution.");
                }
                remoteCleanup.complete(true);
            }
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) interrupted = true;
            if (!cancelled.get()) text("SSH execution failed: " + RemoteRequestProcess.safe(failure.getMessage()) + "\n", true);
            if (process == null) remoteCleanup.complete(true);
            else {
                beginCleanup();
                closeWhenCleanupFinishes(process);
                boolean confirmed = awaitCleanup();
                if (!confirmed) text("Remote state is unknown; use the execution receipt for recovery.\n", true);
            }
            if (cancelled.get()) exit = remoteCleanup.getNow(false) ? 130 : 1;
            else if (exit == 0) exit = 1;
        } finally {
            Process active = process;
            if (active != null) {
                if (active.isAlive()) closeTransport(active);
                RemoteRequestProcess.closeAsync(active);
            }
            notifyAfterTransportExit(active, exit);
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private void notifyAfterTransportExit(Process active, int exit) {
        if (active == null || !active.isAlive()) { notifyProcessTerminated(exit); return; }
        Thread.ofVirtual().name("KaryoForge SSH exit barrier").start(() -> {
            try {
                active.waitFor();
                notifyProcessTerminated(exit);
            } catch (InterruptedException failure) {
                text("The local SSH exit barrier was interrupted; the client state is unknown.\n", true);
                Thread.currentThread().interrupt();
            }
        });
    }

    private CompletableFuture<Void> stream(InputStream input, boolean error) {
        var result = new CompletableFuture<Void>();
        Thread.ofVirtual().name("KaryoForge SSH console stream").start(() -> {
            try (var reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                char[] buffer = new char[4096];
                int count;
                while ((count = reader.read(buffer)) >= 0) text(new String(buffer, 0, count), error);
                result.complete(null);
            } catch (Exception failure) { result.completeExceptionally(failure); }
        });
        return result;
    }

    public void requestCancellation() {
        cancelled.set(true);
        synchronized (launchLock) {
            if (!launching) { remoteCleanup.complete(true); return; }
        }
        beginCleanup();
        Process active = process;
        if (active != null) closeWhenCleanupFinishes(active);
    }

    private void beginCleanup() {
        if (remoteCleanup.isDone() || !cleanupStarted.compareAndSet(false, true)) return;
        Thread.ofVirtual().name("KaryoForge owned SSH cancellation").start(() -> {
            boolean confirmed = false;
            try {
                var result = RemoteRequestProcess.capture(plan.cancelRequest(), Duration.ofSeconds(20));
                result.requireSuccess("Owned SSH cancellation");
                if (!lastLine(result.stdout().text()).equals("KARYOFORGE_CANCELLED " + plan.id())) {
                    throw new IllegalStateException("The remote cancellation receipt differs.");
                }
                confirmed = true;
            } catch (Exception failure) {
                text("SSH cancellation could not be confirmed: " + RemoteRequestProcess.safe(failure.getMessage())
                        + "\nThe remote process may still be running. Receipt: " + plan.receipt() + "\n", true);
            } finally {
                remoteCleanup.complete(confirmed);
                Process active = process;
                if (active != null) closeTransport(active);
            }
        });
    }

    private void closeWhenCleanupFinishes(Process active) {
        remoteCleanup.whenComplete((confirmed, failure) -> closeTransport(active));
    }

    private void closeTransport(Process active) {
        try {
            if (!RemoteRequestProcess.terminate(active)) {
                text("The owned OpenSSH client has not exited; its local state is unknown.\n", true);
            }
        } catch (InterruptedException failure) {
            active.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    private boolean awaitCleanup() {
        try { return remoteCleanup.get(25, TimeUnit.SECONDS); }
        catch (Exception failure) { return false; }
    }

    private static String lastLine(String text) {
        return text.lines().filter(line -> !line.isBlank()).reduce((previous, next) -> next).orElse("");
    }

    private void text(String text, boolean error) {
        notifyTextAvailable(text, error ? ProcessOutputTypes.STDERR : ProcessOutputTypes.STDOUT);
    }

    @Override protected void destroyProcessImpl() { requestCancellation(); }
    @Override protected void detachProcessImpl() { requestCancellation(); }
    @Override public boolean detachIsDefault() { return false; }
    @Override public OutputStream getProcessInput() { return null; }
}
