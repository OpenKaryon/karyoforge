package org.openkaryon.karyoforge.remote;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class SlurmCommands {
    private SlurmCommands() {}
    private static String q(String value) { return RemoteShellArguments.quote(value); }

    private static String header(SlurmReceipt r) {
        return "exec 3>&2\nexec 2>/dev/null\numask 077\n"
                + "cwd=" + q(r.directory()) + "\nparent=" + q(r.directory().replaceAll("/+$", "") + "/.karyoforge-runs")
                + "\ndir=" + q(r.receiptDirectory()) + "\ntoken=" + q(r.token()) + "\n" + COMMON;
    }

    private static final String COMMON = """
            fail() { printf '%s\\n' "$*" >&3; return 125; }
            owner() {
                [ ! -L "$parent" ] && [ ! -L "$dir" ] && [ ! -L "$dir/owner" ] &&
                    [ -f "$dir/owner" ] && [ "$(cat "$dir/owner")" = "$token" ]
            }
            prepare() {
                [ ! -L "$parent" ] || return 125
                mkdir -p -- "$parent" || return 125
                if mkdir -m 700 -- "$dir" 2>/dev/null; then
                    printf '%s\\n' "$token" > "$dir/owner" || return 125
                else
                    n=0
                    while ! owner && [ "$n" -lt 20 ]; do sleep 0.05; n=$((n+1)); done
                fi
                owner || fail 'The Slurm receipt owner differs.'
            }
            read_job() {
                [ ! -L "$dir/job-id" ] && [ -s "$dir/job-id" ] || return 1
                result=$(cat -- "$dir/job-id") || return 125
                id=${result%%;*}
                cluster=''
                case "$result" in *';'*) cluster=${result#*;}; [ -n "$cluster" ] || return 125;; esac
                case "$id" in ''|0*|*[!0-9]*) return 125;; esac
                case "$cluster" in *[!A-Za-z0-9_.-]*|-*) return 125;; esac
            }
            cancel_owned() {
                if [ -n "$cluster" ]; then
                    queue=$(squeue --clusters="$cluster" --states=all --noheader --jobs="$id" --Format='JobID:0|,State:0|,Comment:0') || return 125
                else
                    queue=$(squeue --states=all --noheader --jobs="$id" --Format='JobID:0|,State:0|,Comment:0') || return 125
                fi
                found=0
                while IFS='|' read -r number state comment; do
                    if [ "$number" = "$id" ] && [ "$comment" = "karyoforge:$token" ]; then found=1; break; fi
                done <<KARYOFORGE_QUEUE
            $queue
            KARYOFORGE_QUEUE
                [ "$found" -eq 1 ] || { fail 'Cannot confirm scheduler ownership; no cancellation was sent.'; return 125; }
                case "$state" in COMPLETED|CANCELLED|FAILED|TIMEOUT|NODE_FAIL|OUT_OF_MEMORY|PREEMPTED|BOOT_FAIL|DEADLINE|REVOKED) return 0;; esac
                if [ -n "$cluster" ]; then scancel --clusters="$cluster" "$id" 2>&3
                else scancel "$id" 2>&3
                fi
            }
            """;

    static String submit(SlurmExecutionPlan plan) {
        var r = plan.receipt();
        var o = plan.options();
        var args = new ArrayList<>(List.of("sbatch", "--parsable", "--chdir=" + r.directory(), "--job-name=" + o.name(),
                "--cpus-per-task=" + o.cpus(), "--time=" + o.time(), "--output=" + r.stdout().replace("%", "%%"),
                "--error=" + r.stderr().replace("%", "%%"), "--export=ALL", "--comment=" + r.comment()));
        if (!o.partition().isEmpty()) args.add("--partition=" + o.partition());
        if (!o.memory().isEmpty()) args.add("--mem=" + o.memory());
        String batch = "#!/bin/sh\ncd " + q(r.directory()) + " || exit 125\nexec "
                + RemoteShellArguments.command(plan.arguments(), plan.variables(), plan.inherit()) + "\n";
        String command = RemoteShellArguments.command(args, Map.of(), true);
        return header(r) + "cd \"$cwd\" || exit 125\nprepare || exit 125\n"
                + "(set -C; : > \"$dir/submit\") 2>/dev/null || { fail 'This submission was already attempted; recover its receipt.'; exit 125; }\n"
                + "if [ -f \"$dir/cancel\" ]; then : > \"$dir/preempted\"; printf 'KARYOFORGE_SLURM_PREEMPTED %s\\n' \"$token\"; exit 130; fi\n"
                + "mkdir -p -- " + q(o.logDirectory(r.directory())) + " || exit 125\n"
                + "result=$(printf '%s\\n' " + q(batch) + " | " + command + " 2>&3) || exit $?\n"
                + "printf '%s\\n' \"$result\" > \"$dir/job-id.tmp\" || exit 125\n"
                + "mv -f -- \"$dir/job-id.tmp\" \"$dir/job-id\" || exit 125\nread_job || exit 125\n"
                + "printf 'KARYOFORGE_SLURM_ACK %s %s\\n' \"$token\" \"$result\"\n"
                + "if [ -f \"$dir/cancel\" ]; then cancel_owned || exit 125; fi\n";
    }

    static SshRequest cancelSubmission(SlurmReceipt r, Path local) {
        String script = header(r) + """
                prepare || exit 125
                [ ! -L "$dir/cancel" ] || exit 125
                : > "$dir/cancel" || exit 125
                if [ -e "$dir/job-id" ]; then read_job || exit 125; cancel_owned || exit 125; fi
                printf 'KARYOFORGE_SLURM_CANCEL_MARKED %s\\n' "$token"
                """;
        return script(r, local, script);
    }

    static SshRequest recover(SlurmReceipt r, Path local) {
        return script(r, local, header(r) + """
                owner || exit 125
                if [ ! -e "$dir/job-id" ] && [ ! -L "$dir/preempted" ] && [ -f "$dir/preempted" ]; then
                    printf 'KARYOFORGE_SLURM_PREEMPTED %s\\n' "$token"
                    exit 0
                fi
                read_job || exit 125
                printf 'KARYOFORGE_SLURM_ACK %s %s\\n' "$token" "$result"
                """);
    }

    static SshRequest query(SlurmReceipt r, Path local, String tool, List<String> arguments) {
        var argv = new ArrayList<>(List.of(tool));
        if (!r.cluster().isEmpty()) argv.add("--clusters=" + r.cluster());
        argv.addAll(arguments);
        return script(r, local, "exec " + RemoteShellArguments.command(argv, Map.of("LC_ALL", "C"), true) + "\n");
    }

    static SshRequest read(SlurmReceipt r, Path local, boolean error, long offset, boolean lastLines) {
        if (offset < 0) throw new IllegalArgumentException("Invalid log offset.");
        String file = q(error ? r.stderr() : r.stdout());
        String tail = lastLines ? "tail -n 200 -- " : "tail -c +" + (offset + 1) + " -- ";
        return script(r, local, "test ! -L " + file + " || exit 125\nif [ -f " + file + " ]; then exec " + tail + file + "; fi\n");
    }

    static SshRequest script(SlurmReceipt r, Path local, String body) {
        return SshRequest.create(r.profile(), local != null && Files.isDirectory(local) ? local : null, body);
    }

    static SlurmJob acknowledgement(String output, SlurmReceipt r) {
        String prefix = "KARYOFORGE_SLURM_ACK " + r.token() + " ";
        for (String line : output.lines().toList()) if (line.startsWith(prefix)) return SlurmJob.submitted(line.substring(prefix.length()).strip());
        throw new IllegalArgumentException("No matching server submission receipt was returned.");
    }
}
