package org.openkaryon.karyoforge.remote;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessOutputTypes;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Owns a scheduler submission; completion follows the job rather than the short-lived sbatch client. */
public final class SlurmProcessHandler extends ProcessHandler {
    public static final Key<String> TOKEN = Key.create("org.openkaryon.karyoforge.slurm.token");
    public static final Key<CompletableFuture<Boolean>> REMOTE_TERMINAL = Key.create("org.openkaryon.karyoforge.slurm.terminal");
    private final SlurmJobService service;
    private final SlurmExecutionPlan plan;
    private volatile SlurmReceipt receipt;
    private final AtomicBoolean started = new AtomicBoolean(), cancelled = new AtomicBoolean(), cancelling = new AtomicBoolean();
    private final Object launchLock = new Object();
    private boolean launching;
    private final CompletableFuture<Boolean> terminal = new CompletableFuture<>(), cancellation = new CompletableFuture<>();
    private final Utf8Chunks stdout = new Utf8Chunks(), stderr = new Utf8Chunks();
    private long outOffset, errOffset;
    private boolean logWarning;

    private SlurmProcessHandler(SlurmJobService service, SlurmExecutionPlan plan) {
        this.service = service;
        this.plan = plan;
        receipt = plan.receipt();
        plan.submitRequest();
        putUserData(TOKEN, receipt.token());
        putUserData(REMOTE_TERMINAL, terminal);
    }

    public static SlurmProcessHandler create(Project project, SlurmExecutionPlan plan) {
        var handler = new SlurmProcessHandler(SlurmJobService.getInstance(project), plan);
        RemoteProcessLifetime.getInstance(project).own(handler, handler::requestCancellation);
        return handler;
    }

    @Override public void startNotify() {
        super.startNotify();
        if (started.compareAndSet(false, true)) Thread.ofVirtual().name("KaryoForge Slurm monitor").start(this::run);
    }

    private void run() {
        int exit = 1;
        boolean interrupted = false;
        try {
            synchronized (launchLock) {
                if (cancelled.get()) {
                    save(receipt.withState("CANCELLED", 130, "No submission was started."));
                    terminal.complete(true);
                    exit = 130;
                    return;
                }
                launching = true;
            }
            save(receipt);
            text("Slurm submission " + receipt.token() + "\nRemote receipt: " + receipt.receiptDirectory() + "\n", false);
            var submitted = RemoteRequestProcess.capture(plan.submitRequest(), Duration.ofSeconds(60));
            if (submitted.exitCode() == 130 && preempted(submitted.stdout().text())) {
                save(receipt.withState("CANCELLED", 130, "The server prevented this cancelled submission."));
                terminal.complete(true);
                exit = 130;
                return;
            }
            try { save(receipt.withJob(SlurmCommands.acknowledgement(submitted.stdout().text(), receipt), "")); }
            catch (IllegalArgumentException missing) { save(service.recover(receipt, plan.localDirectory())); }
            if (receipt.jobId().isEmpty()) {
                terminal.complete(true);
                exit = 130;
                return;
            }
            text("Submitted Slurm job " + receipt.jobId() + (receipt.cluster().isEmpty() ? "" : " on " + receipt.cluster()) + "\n", false);
            long unknownSince = 0, cancelDeadline = 0;
            boolean sent = false;
            while (true) {
                if (cancelled.get() && !sent) {
                    save(service.cancel(receipt, plan.localDirectory()));
                    sent = true;
                    cancelDeadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
                    text("Cancellation requested for owned Slurm job " + receipt.jobId() + "\n", false);
                }
                var status = SlurmJobService.query(receipt, plan.localDirectory());
                if (!status.state().equals(receipt.state())) text("Slurm " + receipt.jobId() + ": " + status.state() + "\n", false);
                save(receipt.withJob(status, ""));
                tail();
                if (status.terminal()) {
                    if (status.exitCode() == null) throw new ExecutionException("The scheduler final state has no verified command exit code.");
                    text(stdout.finish(), false);
                    text(stderr.finish(), true);
                    terminal.complete(true);
                    exit = cancelled.get() ? 130 : status.processExitCode();
                    break;
                }
                if (status.state().equals("UNKNOWN")) {
                    if (unknownSince == 0) unknownSince = System.nanoTime();
                    if (System.nanoTime() - unknownSince > Duration.ofSeconds(30).toNanos()) {
                        throw new ExecutionException("No owned final scheduler record is available; completion is unknown.");
                    }
                } else unknownSince = 0;
                if (sent && System.nanoTime() > cancelDeadline) throw new ExecutionException("Scheduler cancellation has no confirmed terminal state.");
                Thread.sleep(1000);
            }
        } catch (Exception failure) {
            interrupted = failure instanceof InterruptedException;
            text("Slurm execution failed: " + RemoteRequestProcess.safe(failure.getMessage()) + "\n", true);
            save(receipt.withState("UNKNOWN", null, RemoteRequestProcess.safe(failure.getMessage())));
            beginCancellation();
            try {
                boolean marked = cancellation.get(25, TimeUnit.SECONDS);
                if (marked) {
                    if (receipt.jobId().isEmpty()) save(service.recover(receipt, plan.localDirectory()));
                    if (receipt.jobId().isEmpty()) { terminal.complete(true); exit = 130; }
                    else {
                        var result = SlurmJobService.query(receipt, plan.localDirectory());
                        if (result.terminal() && result.exitCode() != null) {
                            save(receipt.withJob(result, ""));
                            terminal.complete(true);
                            exit = cancelled.get() ? 130 : result.processExitCode();
                        }
                    }
                }
            } catch (Exception recoveryFailure) {
                text("Slurm recovery or cancellation failed: " + RemoteRequestProcess.safe(recoveryFailure.getMessage()) + "\n", true);
            }
            if (!terminal.isDone()) {
                terminal.complete(false);
                text("Remote state is unknown; the job may still run. Retain the submission receipt for explicit recovery.\n", true);
            }
        } finally {
            if (!terminal.isDone()) terminal.complete(false);
            notifyProcessTerminated(exit);
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private boolean preempted(String output) {
        return output.lines().anyMatch(line -> line.equals("KARYOFORGE_SLURM_PREEMPTED " + receipt.token()));
    }

    private void save(SlurmReceipt value) { service.record(value); receipt = value; }

    public void requestCancellation() {
        cancelled.set(true);
        synchronized (launchLock) { if (!launching) return; }
        beginCancellation();
    }

    private void beginCancellation() {
        if (!cancelling.compareAndSet(false, true)) return;
        Thread.ofVirtual().name("KaryoForge Slurm immediate cancellation").start(() -> {
            boolean confirmed = false;
            try {
                var response = SlurmJobService.capture(SlurmCommands.cancelSubmission(receipt, plan.localDirectory()));
                response.requireSuccess("Owned Slurm cancellation request");
                confirmed = response.stdout().text().lines().anyMatch(line ->
                        line.equals("KARYOFORGE_SLURM_CANCEL_MARKED " + receipt.token()));
                if (!confirmed) throw new ExecutionException("The server cancellation marker differs.");
            } catch (Exception failure) {
                text("Immediate Slurm cancellation could not be confirmed: " + RemoteRequestProcess.safe(failure.getMessage()) + "\n", true);
            } finally { cancellation.complete(confirmed); }
        });
    }

    private void tail() {
        try {
            var out = SlurmJobService.capture(SlurmCommands.read(receipt, plan.localDirectory(), false, outOffset, false));
            out.requireSuccess("Slurm stdout");
            var err = SlurmJobService.capture(SlurmCommands.read(receipt, plan.localDirectory(), true, errOffset, false));
            err.requireSuccess("Slurm stderr");
            outOffset += out.stdout().bytes();
            errOffset += err.stdout().bytes();
            text(stdout.decode(out.stdout().data()), false);
            text(stderr.decode(err.stdout().data()), true);
            if (out.stdout().truncated() || err.stdout().truncated()) {
                if (out.stdout().truncated()) text(stdout.gap(), false);
                if (err.stdout().truncated()) text(stderr.gap(), true);
                text("Console output was capped; full logs remain on the remote host.\n", true);
            }
        } catch (Exception failure) {
            if (!logWarning) {
                logWarning = true;
                text("Cannot read Slurm logs: " + RemoteRequestProcess.safe(failure.getMessage()) + "\n", true);
            }
        }
    }

    private void text(String value, boolean error) {
        if (!value.isEmpty()) notifyTextAvailable(value, error ? ProcessOutputTypes.STDERR : ProcessOutputTypes.STDOUT);
    }

    @Override protected void destroyProcessImpl() { requestCancellation(); }
    @Override protected void detachProcessImpl() { requestCancellation(); }
    @Override public boolean detachIsDefault() { return false; }
    @Override public OutputStream getProcessInput() { return null; }

    static final class Utf8Chunks {
        private final java.nio.charset.CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE);
        private byte[] pending = new byte[0];
        String decode(byte[] bytes) { return decode(bytes, false); }
        String finish() { return decode(new byte[0], true); }
        String gap() { String result = finish(); decoder.reset(); pending = new byte[0]; return result; }
        private String decode(byte[] bytes, boolean end) {
            var input = ByteBuffer.allocate(pending.length + bytes.length).put(pending).put(bytes);
            input.flip();
            var output = CharBuffer.allocate(input.remaining() + 8);
            decoder.decode(input, output, end);
            pending = new byte[input.remaining()];
            input.get(pending);
            if (end) decoder.flush(output);
            output.flip();
            return output.toString();
        }
    }
}
