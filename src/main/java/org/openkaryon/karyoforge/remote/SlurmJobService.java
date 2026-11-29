package org.openkaryon.karyoforge.remote;

import com.intellij.execution.ExecutionException;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.components.StoragePathMacros;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service(Service.Level.PROJECT)
@State(name = "org.openkaryon.karyoforge.remote.slurm", storages = @Storage(StoragePathMacros.WORKSPACE_FILE))
public final class SlurmJobService implements PersistentStateComponent<SlurmJobService.Snapshot> {
    private final Map<String, SlurmReceipt> entries = new LinkedHashMap<>();
    public static SlurmJobService getInstance(Project project) { return project.getService(SlurmJobService.class); }

    public synchronized List<SlurmReceipt> receipts() { return List.copyOf(entries.values()); }

    synchronized void record(SlurmReceipt receipt) {
        var before = entries.get(receipt.token());
        if (before != null && (!before.profile().equals(receipt.profile()) || !before.directory().equals(receipt.directory()) ||
                !before.stdout().equals(receipt.stdout()) || !before.stderr().equals(receipt.stderr()) ||
                (!before.jobId().isEmpty() && (!before.jobId().equals(receipt.jobId()) || !before.cluster().equals(receipt.cluster()))))) {
            throw new IllegalArgumentException("A saved Slurm submission cannot change its original host or identity.");
        }
        if (before != null && !before.jobId().isEmpty() && before.job().terminal() && before.exitCode() != null && !receipt.job().terminal()) return;
        entries.put(receipt.token(), receipt);
        org.openkaryon.karyoforge.usage.UsageUi.preferencesChanged(null);
    }

    public SlurmReceipt recover(SlurmReceipt receipt, Path local) throws ExecutionException {
        if (receipt.jobId().isEmpty() && receipt.state().equals("CANCELLED") && Integer.valueOf(130).equals(receipt.exitCode())) return receipt;
        var result = RemoteRequestProcess.capture(SlurmCommands.recover(receipt, local), Duration.ofSeconds(20));
        result.requireSuccess("Slurm submission recovery");
        SlurmReceipt recovered;
        if (result.stdout().text().lines().anyMatch(line -> line.equals("KARYOFORGE_SLURM_PREEMPTED " + receipt.token()))) {
            recovered = receipt.withState("CANCELLED", 130, "The server prevented this cancelled submission.");
        } else {
            try { recovered = receipt.withJob(SlurmCommands.acknowledgement(result.stdout().text(), receipt), "Recovered the original submission."); }
            catch (IllegalArgumentException invalid) { throw new ExecutionException(invalid.getMessage(), invalid); }
        }
        record(recovered);
        return recovered;
    }

    public SlurmReceipt refresh(SlurmReceipt receipt, Path local) throws ExecutionException {
        var known = receipt.jobId().isEmpty() ? recover(receipt, local) : receipt;
        if (known.jobId().isEmpty()) return known;
        var updated = known.withJob(query(known, local), "");
        record(updated);
        return updated;
    }

    public SlurmReceipt cancel(SlurmReceipt receipt, Path local) throws ExecutionException {
        var known = receipt.jobId().isEmpty() ? recover(receipt, local) : receipt;
        if (known.jobId().isEmpty()) return known;
        var ownership = capture(controller(known, local));
        ownership.requireSuccess("Slurm cancellation ownership");
        SlurmJob job = ownedQueue(ownership.stdout().text(), known, true);
        if (job == null || job.state().equals("UNKNOWN")) throw new ExecutionException("Cannot confirm the saved Slurm submission; no cancellation was sent.");
        if (job.terminal()) {
            var updated = known.withJob(job, "The job has already finished.");
            record(updated);
            return updated;
        }
        var args = List.of(known.jobId());
        capture(SlurmCommands.query(known, local, "scancel", args)).requireSuccess("scancel");
        var updated = known.withState("CANCEL_REQUESTED", null, "Cancellation requested; refresh to confirm the final state.");
        record(updated);
        return updated;
    }

    public RemoteRequestProcess.Output readLog(SlurmReceipt r, Path local, boolean error) throws ExecutionException {
        var result = capture(SlurmCommands.read(r, local, error, 0, true));
        result.requireSuccess("Slurm log read");
        return result.stdout();
    }

    @FunctionalInterface interface Requests {
        RemoteRequestProcess.Result run(SshRequest request) throws ExecutionException;
    }

    static RemoteRequestProcess.Result capture(SshRequest request) throws ExecutionException {
        return RemoteRequestProcess.capture(request, Duration.ofSeconds(20));
    }

    static SlurmJob query(SlurmReceipt r, Path local) throws ExecutionException { return query(r, local, SlurmJobService::capture); }

    static SlurmJob query(SlurmReceipt r, Path local, Requests requests) throws ExecutionException {
        var queue = requests.run(SlurmCommands.query(r, local, "squeue",
                List.of("--noheader", "--jobs=" + r.jobId(), "--Format=JobID:0|,State:0|,Comment:0")));
        boolean purged = queue.exitCode() == 1 && !queue.timedOut() && queue.inputComplete()
                && queue.stderr().text().contains("Invalid job id specified");
        if (!purged) queue.requireSuccess("squeue");
        SlurmJob present = ownedQueue(queue.stdout().text(), r, false);
        if (present != null && !present.terminal() && !present.state().equals("UNKNOWN")) return present;
        var accounting = requests.run(SlurmCommands.query(r, local, "sacct", List.of("--noheader", "--parsable2",
                "--allocations", "--duplicates", "--jobs=" + r.jobId(), "--format=JobIDRaw,State,ExitCode,Comment,StdOut")));
        SlurmJob finished = accounting.exitCode() == 0 && !accounting.timedOut() && accounting.inputComplete()
                ? ownedAccounting(accounting.stdout().text(), r) : null;
        if (finished != null && finished.terminal() && finished.exitCode() != null) return finished;
        var control = requests.run(controller(r, local));
        finished = control.exitCode() == 0 && !control.timedOut() && control.inputComplete()
                ? ownedQueue(control.stdout().text(), r, true) : null;
        return finished == null ? new SlurmJob(r.jobId(), r.cluster(), "UNKNOWN", null) : finished;
    }

    private static SshRequest controller(SlurmReceipt r, Path local) {
        return SlurmCommands.query(r, local, "squeue", List.of("--states=all", "--noheader", "--jobs=" + r.jobId(),
                "--Format=JobID:0|,State:0|,Comment:0|,exit_code:0"));
    }

    static SlurmJob ownedQueue(String output, SlurmReceipt r, boolean control) {
        SlurmJob found = null;
        for (String line : output.lines().toList()) {
            String[] fields = line.strip().split("\\|", -1);
            if (fields.length != (control ? 4 : 3) || !fields[0].strip().equals(r.jobId()) || !fields[2].strip().equals(r.comment())) continue;
            var candidate = new SlurmJob(r.jobId(), r.cluster(), fields[1], control ? SlurmJob.waitExit(fields[3].strip()) : null);
            if (!candidate.terminal()) candidate = new SlurmJob(candidate.id(), candidate.cluster(), candidate.state(), null);
            if (found != null && !found.equals(candidate)) return new SlurmJob(r.jobId(), r.cluster(), "UNKNOWN", null);
            found = candidate;
        }
        return found;
    }

    static SlurmJob ownedAccounting(String output, SlurmReceipt r) {
        SlurmJob found = null;
        for (String line : output.lines().toList()) {
            String[] fields = line.strip().split("\\|", -1);
            if (fields.length < 5 || !fields[0].strip().equals(r.jobId())) continue;
            String path = String.join("|", java.util.Arrays.copyOfRange(fields, 4, fields.length));
            if (path.endsWith("|")) path = path.substring(0, path.length() - 1);
            boolean owned = fields[3].strip().equals(r.comment()) || (fields[3].isBlank() &&
                    (path.equals(r.stdout()) || path.equals(r.stdout().replace("%", "%%"))));
            if (!owned) continue;
            var candidate = new SlurmJob(r.jobId(), r.cluster(), fields[1], SlurmJob.accountingExit(fields[2].strip()));
            if (found != null && !found.equals(candidate)) return new SlurmJob(r.jobId(), r.cluster(), "UNKNOWN", null);
            found = candidate;
        }
        return found;
    }

    @Override public synchronized @NotNull Snapshot getState() {
        var snapshot = new Snapshot();
        for (var receipt : entries.values()) snapshot.jobs.add(SavedJob.from(receipt));
        return snapshot;
    }

    @Override public synchronized void loadState(@NotNull Snapshot snapshot) {
        entries.clear();
        org.openkaryon.karyoforge.usage.UsageUi.preferencesChanged(null);
        if (snapshot.jobs == null) return;
        for (var saved : snapshot.jobs) {
            try {
                var receipt = saved.receipt();
                entries.putIfAbsent(receipt.token(), receipt);
            } catch (IllegalArgumentException | NullPointerException invalid) {
                // Retain other valid receipts without connecting to any host.
            }
        }
    }

    public static final class Snapshot { public List<SavedJob> jobs = new ArrayList<>(); }
    public static final class SavedJob {
        public String token, directory, name, stdout, stderr, jobId = "", cluster = "", state = "SUBMITTING", message = "";
        public Integer exitCode;
        public long submittedAt;
        public RemoteHosts.Entry host = new RemoteHosts.Entry();

        static SavedJob from(SlurmReceipt r) {
            var saved = new SavedJob();
            saved.token = r.token(); saved.directory = r.directory(); saved.name = r.name();
            saved.stdout = r.stdout(); saved.stderr = r.stderr(); saved.jobId = r.jobId(); saved.cluster = r.cluster();
            saved.state = r.state(); saved.exitCode = r.exitCode(); saved.message = r.message(); saved.submittedAt = r.submittedAt();
            var p = r.profile();
            saved.host.id = p.id().toString(); saved.host.name = p.name(); saved.host.host = p.host(); saved.host.port = p.port();
            saved.host.user = p.user(); saved.host.executable = p.executable(); saved.host.workingDirectory = p.workingDirectory();
            saved.host.identity = p.identity() == null ? null : p.identity().toString();
            saved.host.knownHosts = p.knownHosts() == null ? null : p.knownHosts().toString();
            return saved;
        }

        SlurmReceipt receipt() {
            var profile = new RemoteHostProfile(UUID.fromString(host.id), host.name, host.host, host.port, host.user, host.executable,
                    RemoteHosts.pathOrNull(host.identity), RemoteHosts.pathOrNull(host.knownHosts), host.workingDirectory);
            return new SlurmReceipt(token, profile, directory, name, stdout, stderr, jobId, cluster, state, exitCode,
                    RemoteRequestProcess.safe(message), submittedAt);
        }
    }
}
