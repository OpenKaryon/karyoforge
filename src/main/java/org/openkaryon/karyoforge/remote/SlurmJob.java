package org.openkaryon.karyoforge.remote;

import java.util.Locale;
import java.util.Set;

public record SlurmJob(String id, String cluster, String state, Integer exitCode) {
    private static final Set<String> TERMINAL = Set.of("COMPLETED", "CANCELLED", "FAILED", "TIMEOUT",
            "NODE_FAIL", "OUT_OF_MEMORY", "PREEMPTED", "BOOT_FAIL", "DEADLINE", "REVOKED");

    public SlurmJob {
        if (id == null || !id.matches("[1-9][0-9]*")) throw new IllegalArgumentException("Invalid Slurm job ID.");
        if (cluster == null || (!cluster.isEmpty() && !cluster.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*"))) throw new IllegalArgumentException("Invalid Slurm cluster.");
        state = state == null ? "UNKNOWN" : state.strip().toUpperCase(Locale.ROOT).split("[ +]", 2)[0];
        if (!state.matches("[A-Z][A-Z_]*")) state = "UNKNOWN";
        if (exitCode != null && (exitCode < 0 || exitCode > 255)) throw new IllegalArgumentException("Invalid Slurm exit status.");
    }

    public static SlurmJob submitted(String value) {
        if (value == null || !value.matches("[1-9][0-9]*(?:;[A-Za-z0-9_][A-Za-z0-9_.-]*)?")) throw new IllegalArgumentException("sbatch did not return one parsable job ID.");
        String[] parts = value.split(";", -1);
        return new SlurmJob(parts[0], parts.length == 2 ? parts[1] : "", "SUBMITTED", null);
    }

    public boolean terminal() { return TERMINAL.contains(state); }
    public int processExitCode() {
        if (!terminal() || exitCode == null) return 1;
        return state.equals("COMPLETED") ? exitCode : exitCode == 0 ? 1 : exitCode;
    }

    static Integer accountingExit(String value) {
        if (!value.matches("[0-9]+:[0-9]+")) return null;
        try {
            String[] parts = value.split(":");
            int code = Integer.parseInt(parts[0]), signal = Integer.parseInt(parts[1]);
            if (code > 255 || signal > 127) return null;
            return signal == 0 ? code : Math.min(255, 128 + signal);
        } catch (NumberFormatException invalid) { return null; }
    }

    static Integer waitExit(String value) {
        try {
            int raw = Integer.parseInt(value);
            if (raw < 0 || raw > 65535) return null;
            if ((raw & 255) == 0) return raw >>> 8;
            int signal = raw & 127;
            if ((raw & 65280) != 0 || signal == 0 || signal == 127) return null;
            return Math.min(255, 128 + signal);
        } catch (NumberFormatException invalid) { return null; }
    }
}
