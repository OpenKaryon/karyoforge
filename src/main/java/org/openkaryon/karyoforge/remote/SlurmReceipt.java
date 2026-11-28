package org.openkaryon.karyoforge.remote;

import java.util.Objects;
import java.util.UUID;

public record SlurmReceipt(String token, RemoteHostProfile profile, String directory, String name,
                            String stdout, String stderr, String jobId, String cluster, String state,
                            Integer exitCode, String message, long submittedAt) {
    public SlurmReceipt {
        if (!UUID.fromString(token).toString().equals(token)) throw new IllegalArgumentException("Invalid submission token.");
        Objects.requireNonNull(profile);
        directory = RemoteShellArguments.directory(directory);
        stdout = RemoteShellArguments.directory(stdout);
        stderr = RemoteShellArguments.directory(stderr);
        if (name == null || name.isBlank() || name.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Invalid Slurm name.");
        if (jobId == null || cluster == null || state == null || message == null || submittedAt < 0) throw new IllegalArgumentException("Invalid Slurm receipt.");
        if (!stdout.endsWith("/" + token + ".out") || !stderr.endsWith("/" + token + ".err")) throw new IllegalArgumentException("Slurm logs must identify this submission.");
        state = new SlurmJob(jobId.isEmpty() ? "1" : jobId, cluster, state, exitCode).state();
    }

    public String comment() { return "karyoforge:" + token; }
    public String receiptDirectory() { return directory.replaceAll("/+$", "") + "/.karyoforge-runs/slurm-" + token; }
    public SlurmJob job() { return new SlurmJob(jobId, cluster, state, exitCode); }
    public SlurmReceipt withJob(SlurmJob job, String detail) {
        return new SlurmReceipt(token, profile, directory, name, stdout, stderr, job.id(), job.cluster(),
                job.state(), job.exitCode(), detail, submittedAt);
    }
    public SlurmReceipt withState(String value, Integer code, String detail) {
        return new SlurmReceipt(token, profile, directory, name, stdout, stderr, jobId, cluster, value, code, detail, submittedAt);
    }
}
