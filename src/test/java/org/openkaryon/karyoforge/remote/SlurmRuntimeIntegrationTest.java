package org.openkaryon.karyoforge.remote;

import com.intellij.execution.process.CapturingProcessAdapter;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.util.xmlb.XmlSerializer;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class SlurmRuntimeIntegrationTest extends BasePlatformTestCase {
    public void testRealBatchPreservesLiteralDataLogsExitAndOriginalReceipt() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            fixture.write("batch-probe.py", """
                    import os,sys
                    from pathlib import Path
                    assert sys.argv[1:]==['two words','','literal;$()']
                    assert os.environ['OPENKARYON_BATCH']=="quote',=value\\nsecond line"
                    assert os.environ['PATH']=='/usr/bin:/bin'
                    Path('batch-result.txt').write_text('owned batch result')
                    print('owned Slurm stdout €漢',flush=True)
                    print('owned Slurm stderr',file=sys.stderr,flush=True)
                    sys.exit(7)
                    """);
            var plan = SlurmExecutionPlan.create(fixture.profile(), null, fixture.directory(),
                    List.of("python3", "-u", "batch-probe.py", "two words", "", "literal;$()"),
                    Map.of("OPENKARYON_BATCH", "quote',=value\nsecond line"), false,
                    new SlurmOptions("owned native batch", "compute", "00:01:00", 1, "16M", "logs % literal|data"));
            var handler = SlurmProcessHandler.create(getProject(), plan);
            fixture.track(handler);
            var output = new CapturingProcessAdapter();
            handler.addProcessListener(output);
            handler.startNotify();
            PlatformTestUtil.waitWithEventsDispatching("The actual Slurm batch ends", handler::isProcessTerminated, 60);
            assertEquals(output.getOutput().getStderr(), 7, handler.getExitCode().intValue());
            assertEquals(Boolean.TRUE, handler.getUserData(SlurmProcessHandler.REMOTE_TERMINAL).get());
            assertTrue(output.getOutput().getStdout(), output.getOutput().getStdout().contains("owned Slurm stdout €漢"));
            assertTrue(output.getOutput().getStderr().contains("owned Slurm stderr"));
            assertEquals("owned batch result", fixture.read("batch-result.txt"));
            var service = SlurmJobService.getInstance(getProject());
            var receipt = service.receipts().stream().filter(r -> r.token().equals(plan.receipt().token())).findFirst().orElseThrow();
            assertEquals("FAILED", receipt.state());
            assertEquals(Integer.valueOf(7), receipt.exitCode());
            var out = background(() -> service.readLog(receipt, null, false));
            assertTrue(out.text(), out.text().contains("owned Slurm stdout €漢"));
            assertEquals(plan.receipt().profile(), receipt.profile());
        }
    }

    public void testLostLocalAcknowledgementRecoversTheOriginalJobWithoutResubmission() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            fixture.write("once.py", """
                    from pathlib import Path
                    import sys
                    p=Path('counter.txt')
                    p.write_text(str(int(p.read_text())+1) if p.exists() else '1')
                    sys.exit(7)
                    """);
            var plan = SlurmExecutionPlan.create(fixture.profile(), null, fixture.directory(),
                    List.of("python3", "once.py"), Map.of(), true,
                    new SlurmOptions("owned recovery", "compute", "00:01:00", 1, "", ""));
            SshFixtureSupport.capture(plan.submitRequest()).requireSuccess("Submit through the actual scheduler");
            var replay = SshFixtureSupport.capture(plan.submitRequest());
            assertEquals(replay.stderr().text(), 125, replay.exitCode());
            var service = new SlurmJobService();
            service.record(plan.receipt());
            var restored = new SlurmJobService();
            restored.loadState(XmlSerializer.deserialize(XmlSerializer.serialize(service.getState()), SlurmJobService.Snapshot.class));
            var recovered = background(() -> restored.recover(restored.receipts().getFirst(), null));
            assertFalse(recovered.jobId().isEmpty());
            SlurmReceipt current = recovered;
            for (int attempt = 0; attempt < 30 && !current.job().terminal(); attempt++) {
                SlurmReceipt previous = current;
                current = background(() -> restored.refresh(previous, null));
                if (!current.job().terminal()) Thread.sleep(100);
            }
            assertEquals("FAILED", current.state());
            assertEquals(Integer.valueOf(7), current.exitCode());
            assertEquals("1", fixture.read("counter.txt"));
        }
    }

    public void testStopCancelsOnlyItsOwnJobWhileAnIndependentJobContinues() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            var first = waiting(fixture, "first");
            var independent = waiting(fixture, "independent");
            first.process().requestCancellation();
            await(first.process(), first.output(), 40);
            assertEquals(130, first.process().getExitCode().intValue());
            assertFalse(independent.process().isProcessTerminated());
            var service = SlurmJobService.getInstance(getProject());
            var other = service.receipts().stream().filter(r -> r.token().equals(independent.plan().receipt().token())).findFirst().orElseThrow();
            assertEquals("RUNNING", background(() -> service.refresh(other, null)).state());
            independent.process().requestCancellation();
            await(independent.process(), independent.output(), 40);
        }
    }

    public void testAnEarlyServerCancellationPreventsSubmission() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            var plan = SlurmExecutionPlan.create(fixture.profile(), null, fixture.directory(),
                    List.of("python3", "-c", "from pathlib import Path;Path('must-not-run').write_text('unexpected')"),
                    Map.of(), false, SlurmOptions.defaults());
            SshFixtureSupport.capture(SlurmCommands.cancelSubmission(plan.receipt(), null)).requireSuccess("Mark an early cancellation");
            var process = SlurmProcessHandler.create(getProject(), plan);
            fixture.track(process);
            var output = new CapturingProcessAdapter();
            process.addProcessListener(output);
            process.startNotify();
            await(process, output, 35);
            assertEquals(130, process.getExitCode().intValue());
            fixture.command("test ! -e " + RemoteShellArguments.quote(fixture.directory() + "/must-not-run") + "\n")
                    .requireSuccess("The early-cancelled command did not run");
            var recovered = background(() -> new SlurmJobService().recover(plan.receipt(), null));
            assertEquals("CANCELLED", recovered.state());
            assertEquals("", recovered.jobId());
        }
    }

    public void testForeignIdsAndOwnershipTextInAJobNameCannotRedirectCancellation() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            var owned = waiting(fixture, "owner");
            var other = waiting(fixture, "decoy " + owned.plan().receipt().comment());
            var service = SlurmJobService.getInstance(getProject());
            var saved = service.receipts().stream().filter(r -> r.token().equals(owned.plan().receipt().token())).findFirst().orElseThrow();
            var foreign = service.receipts().stream().filter(r -> r.token().equals(other.plan().receipt().token())).findFirst().orElseThrow();
            var forged = saved.withJob(foreign.job(), "");
            try {
                background(() -> service.cancel(forged, null));
                fail("Cancellation must require the dedicated ownership column.");
            } catch (AssertionError expected) {
                String detail = expected.toString();
                for (Throwable cause = expected.getCause(); cause != null; cause = cause.getCause()) detail += cause.toString();
                assertTrue(detail, detail.contains("Cannot confirm"));
            }
            assertFalse(other.process().isProcessTerminated());
            String original = saved.jobId() + (saved.cluster().isEmpty() ? "" : ";" + saved.cluster());
            String path = RemoteShellArguments.quote(saved.receiptDirectory() + "/job-id");
            try {
                for (String invalid : List.of(foreign.jobId(), original + "\n" + foreign.jobId(), original + ";")) {
                    fixture.command("printf '%s\\n' " + RemoteShellArguments.quote(invalid) + " > " + path + "\n")
                            .requireSuccess("Prepare a controlled invalid server receipt");
                    var rejected = SshFixtureSupport.capture(SlurmCommands.cancelSubmission(saved, null));
                    assertEquals(rejected.stderr().text(), 125, rejected.exitCode());
                    assertFalse(owned.process().isProcessTerminated());
                    assertFalse(other.process().isProcessTerminated());
                    assertEquals("RUNNING", background(() -> service.refresh(foreign, null)).state());
                }
            } finally {
                fixture.command("printf '%s\\n' " + RemoteShellArguments.quote(original) + " > " + path + "\n")
                        .requireSuccess("Restore the original owned server receipt");
            }
            owned.process().requestCancellation();
            other.process().requestCancellation();
            await(owned.process(), owned.output(), 40);
            await(other.process(), other.output(), 40);
        }
    }

    public void testDetachAndProjectLifetimeDisposalConfirmSchedulerCancellation() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            var detached = waiting(fixture, "detach");
            detached.process().detachProcess();
            await(detached.process(), detached.output(), 40);
            assertEquals(130, detached.process().getExitCode().intValue());
            var disposed = waiting(fixture, "dispose");
            var lifetime = new RemoteProcessLifetime();
            lifetime.own(disposed.process(), disposed.process()::requestCancellation);
            lifetime.dispose();
            await(disposed.process(), disposed.output(), 40);
            assertEquals(130, disposed.process().getExitCode().intValue());
        }
    }

    public void testCancellationDuringTheActualSbatchCallIsNotLostBeforeAcknowledgement() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            String bin = fixture.directory() + "/bin";
            fixture.command("mkdir -m 700 -- " + RemoteShellArguments.quote(bin) + "\n").requireSuccess("Prepare an owned delayed launcher");
            String wrapper = "#!/bin/sh\nprintf 'ready' > " + RemoteShellArguments.quote(fixture.directory() + "/submit.ready")
                    + "\nsleep 2\nexec /usr/bin/sbatch \"$@\"\n";
            fixture.command("printf '%s' " + RemoteShellArguments.quote(wrapper) + " > " + RemoteShellArguments.quote(bin + "/sbatch")
                    + "\nchmod 700 -- " + RemoteShellArguments.quote(bin + "/sbatch") + "\n").requireSuccess("Prepare the in-flight submit fixture");
            var plan = SlurmExecutionPlan.create(fixture.profile(), null, fixture.directory(), List.of("sleep", "120"),
                    Map.of(), false, new SlurmOptions("owned delayed acknowledgement", "compute", "00:01:00", 1, "", ""));
            var request = SshRequest.create(fixture.profile(), null,
                    "PATH=" + RemoteShellArguments.quote(bin) + ":\"$PATH\"; export PATH\n" + SlurmCommands.submit(plan));
            var response = AppExecutorUtil.getAppExecutorService().submit(() -> RemoteRequestProcess.capture(request, java.time.Duration.ofSeconds(30)));
            boolean started = false;
            for (int attempt = 0; attempt < 30; attempt++) {
                var exists = fixture.command("test -s " + RemoteShellArguments.quote(fixture.directory() + "/submit.ready") + "\n");
                if (exists.exitCode() == 0) { started = true; break; }
            }
            assertTrue("The real sbatch call must be in flight before cancellation", started);
            SshFixtureSupport.capture(SlurmCommands.cancelSubmission(plan.receipt(), null)).requireSuccess("Cancel while the submission is in flight");
            PlatformTestUtil.waitForFuture(response, 35_000).requireSuccess("The in-flight submission returned its original receipt");
            var service = new SlurmJobService();
            var current = background(() -> service.recover(plan.receipt(), null));
            for (int attempt = 0; attempt < 30 && !current.job().terminal(); attempt++) {
                SlurmReceipt previous = current;
                current = background(() -> service.refresh(previous, null));
                if (!current.job().terminal()) Thread.sleep(100);
            }
            assertEquals("CANCELLED", current.state());
        }
    }

    public void testUnreachableDestinationRetainsAnUnknownRecoverableReceipt() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            int closed;
            try (var socket = new java.net.ServerSocket(0)) { closed = socket.getLocalPort(); }
            var p = fixture.profile();
            var profile = new RemoteHostProfile(p.id(), p.name(), p.host(), closed, p.user(), p.executable(), p.identity(), p.knownHosts(), p.workingDirectory());
            var plan = SlurmExecutionPlan.create(profile, null, fixture.directory(), List.of("python3", "--version"), Map.of(), true, SlurmOptions.defaults());
            var process = SlurmProcessHandler.create(getProject(), plan);
            fixture.track(process);
            var output = new CapturingProcessAdapter();
            process.addProcessListener(output);
            process.startNotify();
            PlatformTestUtil.waitWithEventsDispatching("The unavailable scheduler reports unknown state", process::isProcessTerminated, 40);
            assertTrue(process.getExitCode().intValue() != 0);
            assertEquals(Boolean.FALSE, process.getUserData(SlurmProcessHandler.REMOTE_TERMINAL).get());
            var saved = SlurmJobService.getInstance(getProject()).receipts().stream()
                    .filter(r -> r.token().equals(plan.receipt().token())).findFirst().orElseThrow();
            assertEquals("UNKNOWN", saved.state());
            assertTrue(output.getOutput().getStderr(), output.getOutput().getStderr().contains("Remote state is unknown"));
        }
    }

    private Running waiting(SshFixtureSupport fixture, String name) {
        var plan = SlurmExecutionPlan.create(fixture.profile(), null, fixture.directory(),
                List.of("python3", "-u", "-c", "import time;print('owned job ready',flush=True);time.sleep(120)"),
                Map.of(), true, new SlurmOptions(name, "compute", "00:01:00", 1, "", ""));
        var process = SlurmProcessHandler.create(getProject(), plan);
        fixture.track(process);
        var output = new CapturingProcessAdapter();
        process.addProcessListener(output);
        process.startNotify();
        PlatformTestUtil.waitWithEventsDispatching("The actual scheduler job starts",
                () -> output.getOutput().getStdout().contains("owned job ready") || process.isProcessTerminated(), 35);
        assertFalse(output.getOutput().getStderr(), process.isProcessTerminated());
        return new Running(plan, process, output);
    }

    private void await(SlurmProcessHandler process, CapturingProcessAdapter output, int seconds) throws Exception {
        PlatformTestUtil.waitWithEventsDispatching("The owned scheduler job reaches its final state", process::isProcessTerminated, seconds);
        assertEquals(output.getOutput().getStderr(), Boolean.TRUE, process.getUserData(SlurmProcessHandler.REMOTE_TERMINAL).get());
    }

    private record Running(SlurmExecutionPlan plan, SlurmProcessHandler process, CapturingProcessAdapter output) {}

    private <T> T background(java.util.concurrent.Callable<T> action) {
        return PlatformTestUtil.waitForFuture(AppExecutorUtil.getAppExecutorService().submit(action), 30_000);
    }
}
