package org.openkaryon.karyoforge.remote;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.concurrency.AppExecutorUtil;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class SshProtocolIntegrationTest extends BasePlatformTestCase {
    public void testActualSshPreservesLiteralArgumentsEnvironmentAndExitSeven() throws Exception {
        try (var fixture = new OwnedCase()) {
            String value = "quote' comma,=equals;$(printf unsafe > must-not-execute)\nnext line";
            String encoded = java.util.Base64.getEncoder().encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String program = "import base64,os,sys;assert os.environ['OPENKARYON_VALUE']==base64.b64decode('" + encoded + "').decode();"
                    + "print(repr(sys.argv[1:]));print(repr(os.environ['OPENKARYON_VALUE']));"
                    + "print(os.getcwd());print('owned SSH stderr',file=sys.stderr);sys.exit(7)";
            var plan = SshExecutionPlan.create(fixture.profile, null, fixture.cwd,
                    List.of("python3", "-c", program, "two words", "", "literal;$()"),
                    Map.of("OPENKARYON_VALUE", value), false);
            fixture.plans.add(plan);
            var result = capture(plan.startRequest());
            assertFalse(result.toString(), result.timedOut());
            assertTrue(result.toString(), result.inputComplete());
            assertEquals(result.stderr().text(), 7, result.exitCode());
            assertTrue(result.stdout().text(), result.stdout().text().contains("['two words', '', 'literal;$()']"));
            assertTrue(result.stdout().text(), result.stdout().text().contains("quote"));
            assertTrue(result.stdout().text(), result.stdout().text().contains("next line"));
            assertTrue(result.stdout().text(), result.stdout().text().contains(fixture.cwd));
            assertTrue(result.stderr().text(), result.stderr().text().contains("owned SSH stderr"));
            assertFalse("Shell job diagnostics must not expose the control script or literal environment",
                    result.stderr().text().contains("owner()") || result.stderr().text().contains("must-not-execute"));
            fixture.command("test ! -e " + q(fixture.cwd + "/must-not-execute") + "\n").requireSuccess("Literal environment remains data");
            var status = capture(plan.statusRequest());
            status.requireSuccess("Owned SSH status");
            assertEquals("KARYOFORGE_EXIT " + plan.id() + " 7", status.stdout().text().strip());
        }
    }

    public void testCancellationBeforeLaunchPreventsTheRemoteCommand() throws Exception {
        try (var fixture = new OwnedCase()) {
            var plan = SshExecutionPlan.create(fixture.profile, null, fixture.cwd,
                    List.of("python3", "-c", "from pathlib import Path;Path('must-not-run').write_text('unexpected')"), Map.of(), false);
            fixture.plans.add(plan);
            capture(plan.cancelRequest()).requireSuccess("Cancel before launch");
            var result = capture(plan.startRequest());
            assertEquals(result.stderr().text(), 130, result.exitCode());
            fixture.command("test ! -e " + q(fixture.cwd + "/must-not-run") + "\n").requireSuccess("No cancelled command");
        }
    }

    public void testStopEscalatesForATermIgnoringChildAndPreservesAnotherExecution() throws Exception {
        try (var fixture = new OwnedCase()) {
            var control = fixture.control();
            String child = """
                    import os,signal,time
                    from pathlib import Path
                    signal.signal(signal.SIGTERM, signal.SIG_IGN)
                    fields=Path('/proc/self/stat').read_text().rsplit(') ',1)[1].split()
                    Path('child.identity').write_text(str(os.getpid())+' '+fields[19])
                    Path('ready').write_text('ready')
                    time.sleep(120)
                    """;
            String parent = "import subprocess,sys,time;subprocess.Popen([sys.executable,'-c',"
                    + new Gson().toJson(child) + "]);time.sleep(120)";
            var plan = fixture.plan(parent);
            var running = fixture.start(plan);
            fixture.await("ready", running);
            fixture.await("control.tick", control);
            String before = fixture.command("cat " + q(fixture.cwd + "/control.tick") + "\n").stdout().text();
            var cancelled = capture(plan.cancelRequest());
            cancelled.requireSuccess("Cancel owned process group");
            assertEquals("KARYOFORGE_CANCELLED " + plan.id(), cancelled.stdout().text().strip());
            var result = PlatformTestUtil.waitForFuture(running, 20_000);
            assertFalse(result.toString(), result.timedOut());
            assertEquals(result.stderr().text(), 130, result.exitCode());
            assertFalse("The independent execution must remain active", control.isDone());
            String after = fixture.command("cat " + q(fixture.cwd + "/control.tick") + "\n").stdout().text();
            assertFalse("The independent execution must keep progressing", before.equals(after));
            String verify = """
                    from pathlib import Path
                    pid,tick=Path('child.identity').read_text().split()
                    path=Path('/proc')/pid/'stat'
                    if path.exists():
                        fields=path.read_text().rsplit(') ',1)[1].split()
                        assert fields[19]!=tick or fields[0] in ('Z','X'), fields
                    """;
            fixture.python(verify).requireSuccess("TERM-ignoring child is no longer active");
        }
    }

    public void testACompleteForeignPidReceiptCannotRedirectCancellation() throws Exception {
        try (var fixture = new OwnedCase()) {
            var controlPlan = fixture.plan("""
                    import os,time
                    from pathlib import Path
                    while True:
                        Path('control.tick.tmp').write_text(str(time.monotonic_ns()))
                        os.replace('control.tick.tmp','control.tick')
                        time.sleep(0.1)
                    """);
            var control = fixture.start(controlPlan);
            var plan = fixture.plan("from pathlib import Path;import time;Path('ready').write_text('ready');time.sleep(120)");
            var running = fixture.start(plan);
            fixture.await("ready", running);
            fixture.await("control.tick", control);
            String original = fixture.command("cat " + q(plan.receipt() + "/pid") + "\n").stdout().text().strip();
            String foreign = fixture.command("cat " + q(controlPlan.receipt() + "/pid") + "\n").stdout().text().strip();
            assertTrue(foreign, foreign.endsWith(controlPlan.id()));
            String forged = foreign.substring(0, foreign.length() - controlPlan.id().length()) + plan.id();
            try {
                fixture.command("printf '%s\\n' " + q(forged) + " > " + q(plan.receipt() + "/pid") + "\n")
                        .requireSuccess("Prepare a controlled foreign identity");
                var rejected = capture(plan.cancelRequest());
                assertEquals(rejected.stderr().text(), 125, rejected.exitCode());
                assertTrue(rejected.stderr().text(), rejected.stderr().text().contains("identity differs"));
                assertFalse("No signal may reach the independent execution", control.isDone());
                String first = fixture.command("cat " + q(fixture.cwd + "/control.tick") + "\n").stdout().text();
                String second = fixture.command("sleep 0.2\ncat " + q(fixture.cwd + "/control.tick") + "\n").stdout().text();
                assertFalse(first.equals(second));
            } finally {
                fixture.command("printf '%s\\n' " + q(original) + " > " + q(plan.receipt() + "/pid") + "\n")
                        .requireSuccess("Restore the owned identity receipt");
            }
        }
    }

    public void testManagedIdeProcessPreservesRemoteExitAndConfirmsTransportExit() throws Exception {
        try (var fixture = new OwnedCase()) {
            var plan = fixture.plan("import sys,time;time.sleep(0.5);print('managed SSH stdout');sys.exit(7)");
            fixture.plans.add(plan);
            var handler = ManagedSshProcessHandler.create(getProject(), plan);
            var output = new com.intellij.execution.process.CapturingProcessAdapter();
            handler.addProcessListener(output);
            handler.startNotify();
            try {
                PlatformTestUtil.waitWithEventsDispatching("The managed SSH execution terminates",
                        handler::isProcessTerminated, 30);
                assertEquals(output.getOutput().getStderr(), 7, handler.getExitCode().intValue());
                assertTrue(output.getOutput().getStdout().contains("managed SSH stdout"));
                assertEquals(Boolean.TRUE, handler.getUserData(ManagedSshProcessHandler.REMOTE_CLEANUP).get());
                Long pid = handler.getUserData(ManagedSshProcessHandler.TRANSPORT_PID);
                assertNotNull(pid);
                assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
            } finally {
                if (!handler.isProcessTerminated()) handler.requestCancellation();
            }
        }
    }

    public void testLegitimateExit255IsVerifiedAgainstItsRemoteReceipt() throws Exception {
        try (var fixture = new OwnedCase()) {
            var plan = fixture.plan("import sys;print('remote exit 255');sys.exit(255)");
            fixture.plans.add(plan);
            var handler = ManagedSshProcessHandler.create(getProject(), plan);
            var output = new com.intellij.execution.process.CapturingProcessAdapter();
            handler.addProcessListener(output);
            handler.startNotify();
            try {
                PlatformTestUtil.waitWithEventsDispatching("The remote exit 255 is verified", handler::isProcessTerminated, 30);
                assertEquals(output.getOutput().getStderr(), 255, handler.getExitCode().intValue());
                assertTrue(output.getOutput().getStdout().contains("remote exit 255"));
                assertEquals(Boolean.TRUE, handler.getUserData(ManagedSshProcessHandler.REMOTE_CLEANUP).get());
                assertFalse(output.getOutput().getStderr(), output.getOutput().getStderr().contains("unknown"));
            } finally {
                if (!handler.isProcessTerminated()) handler.requestCancellation();
            }
        }
    }

    public void testProjectLifetimeDisposalCancelsTheActiveOwnedGroup() throws Exception {
        verifySessionClosure(false);
    }

    public void testDetachingTheConsoleCancelsTheActiveOwnedGroup() throws Exception {
        verifySessionClosure(true);
    }

    private void verifySessionClosure(boolean detach) throws Exception {
        try (var fixture = new OwnedCase()) {
            var plan = fixture.plan("from pathlib import Path;import time;Path('ready').write_text('ready');time.sleep(120)");
            fixture.plans.add(plan);
            var handler = new ManagedSshProcessHandler(plan);
            var lifetime = new RemoteProcessLifetime();
            lifetime.own(handler, handler::requestCancellation);
            handler.startNotify();
            try {
                boolean ready = false;
                for (int attempt = 0; attempt < 30; attempt++) {
                    var result = fixture.command("test -s " + q(fixture.cwd + "/ready") + "\n");
                    if (result.exitCode() == 0) { ready = true; break; }
                    assertFalse(handler.isProcessTerminated());
                }
                assertTrue("The owned remote group must be active before session closure", ready);
                if (detach) handler.detachProcess(); else lifetime.dispose();
                PlatformTestUtil.waitWithEventsDispatching("Session closure confirms remote cancellation",
                        handler::isProcessTerminated, 35);
                assertEquals(130, handler.getExitCode().intValue());
                assertEquals(Boolean.TRUE, handler.getUserData(ManagedSshProcessHandler.REMOTE_CLEANUP).get());
                Long pid = handler.getUserData(ManagedSshProcessHandler.TRANSPORT_PID);
                assertNotNull(pid);
                assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
                var status = capture(plan.statusRequest());
                status.requireSuccess("Session closure receipt");
                assertEquals("KARYOFORGE_EXIT " + plan.id() + " 130", status.stdout().text().strip());
            } finally {
                lifetime.dispose();
                if (!handler.isProcessTerminated()) handler.requestCancellation();
            }
        }
    }

    public void testUnreachableDestinationReportsUnknownRemoteState() throws Exception {
        try (var fixture = new OwnedCase()) {
            int closedPort;
            try (var listener = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
                closedPort = listener.getLocalPort();
            }
            var source = fixture.profile;
            var profile = new RemoteHostProfile(source.id(), source.name(), source.host(), closedPort, source.user(),
                    source.executable(), source.identity(), source.knownHosts(), source.workingDirectory());
            var plan = SshExecutionPlan.create(profile, null, fixture.cwd, List.of("python3", "-c", "print('must not run')"),
                    Map.of(), false);
            var handler = new ManagedSshProcessHandler(plan);
            var output = new com.intellij.execution.process.CapturingProcessAdapter();
            handler.addProcessListener(output);
            handler.startNotify();
            try {
                PlatformTestUtil.waitWithEventsDispatching("The unreachable SSH destination fails", handler::isProcessTerminated, 35);
                assertTrue(handler.getExitCode().intValue() != 0);
                assertEquals(Boolean.FALSE, handler.getUserData(ManagedSshProcessHandler.REMOTE_CLEANUP).get());
                assertTrue(output.getOutput().getStderr(), output.getOutput().getStderr().contains("unknown"));
                assertFalse(output.getOutput().getStdout().contains("must not run"));
                Long pid = handler.getUserData(ManagedSshProcessHandler.TRANSPORT_PID);
                assertNotNull(pid);
                assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
            } finally {
                if (!handler.isProcessTerminated()) handler.requestCancellation();
            }
        }
    }

    private RemoteRequestProcess.Result capture(SshRequest request) {
        return PlatformTestUtil.waitForFuture(AppExecutorUtil.getAppExecutorService().submit(
                () -> RemoteRequestProcess.capture(request, Duration.ofSeconds(15))), 20_000);
    }

    private final class OwnedCase implements AutoCloseable {
        private final RemoteHostProfile profile;
        private final String root;
        private final String rootOwner;
        private final String id = UUID.randomUUID().toString();
        private final String base;
        private final String cwd;
        private final List<SshExecutionPlan> plans = new ArrayList<>();
        private final List<java.util.concurrent.Future<RemoteRequestProcess.Result>> running = new ArrayList<>();

        private OwnedCase() throws Exception {
            Path file = Path.of(System.getProperty("karyoforge.ssh.fixture", ""));
            JsonObject json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            assertEquals("karyoforge-owned-local-ssh-fixture", text(json, "purpose"));
            assertEquals("127.0.0.1", text(json, "host"));
            rootOwner = UUID.fromString(text(json, "remoteOwner")).toString();
            root = RemoteShellArguments.directory(text(json, "remoteRoot"));
            assertTrue("The SSH fixture root must include its explicit owner ID", root.endsWith(rootOwner));
            base = root + "/case-" + id;
            cwd = base + "/quoted path's directory";
            profile = new RemoteHostProfile(UUID.randomUUID(), "Owned SSH fixture", text(json, "host"),
                    json.get("port").getAsInt(), text(json, "user"), text(json, "executable"),
                    Path.of(text(json, "identity")), Path.of(text(json, "knownHosts")), root);
            String setup = "test \"$(cat " + q(root + "/owner") + ")\" = " + q(rootOwner) + " || exit 125\n"
                    + "mkdir -m 700 -- " + q(base) + " || exit 125\n"
                    + "printf '%s\\n' " + q(id) + " > " + q(base + "/owner") + "\n"
                    + "mkdir -m 700 -- " + q(cwd) + "\n";
            capture(SshRequest.create(profile, null, setup)).requireSuccess("Prepare owned SSH case");
        }

        private SshExecutionPlan plan(String python) {
            return SshExecutionPlan.create(profile, null, cwd, List.of("python3", "-c", python), Map.of(), false);
        }

        private java.util.concurrent.Future<RemoteRequestProcess.Result> start(SshExecutionPlan plan) {
            plans.add(plan);
            var future = AppExecutorUtil.getAppExecutorService().submit(
                    () -> RemoteRequestProcess.capture(plan.startRequest(), Duration.ofSeconds(45)));
            running.add(future);
            return future;
        }

        private java.util.concurrent.Future<RemoteRequestProcess.Result> control() {
            return start(plan("""
                    import os,time
                    from pathlib import Path
                    while True:
                        Path('control.tick.tmp').write_text(str(time.monotonic_ns()))
                        os.replace('control.tick.tmp','control.tick')
                        time.sleep(0.1)
                    """));
        }

        private RemoteRequestProcess.Result command(String script) { return capture(SshRequest.create(profile, null, script)); }

        private RemoteRequestProcess.Result python(String program) {
            return command("cd " + q(cwd) + " || exit 125\n"
                    + RemoteShellArguments.command(List.of("python3", "-c", program), Map.of(), false) + "\n");
        }

        private void await(String name, java.util.concurrent.Future<RemoteRequestProcess.Result> future) throws Exception {
            for (int attempt = 0; attempt < 30; attempt++) {
                var result = command("test -s " + q(cwd + "/" + name) + "\n");
                if (result.exitCode() == 0) return;
                assertEquals(result.stderr().text(), 1, result.exitCode());
                if (future.isDone()) {
                    var ended = future.get();
                    fail("The SSH fixture exited before readiness: " + ended.stdout().text() + ended.stderr().text());
                }
            }
            fail("The owned SSH process did not publish " + name);
        }

        @Override public void close() throws Exception {
            for (var plan : plans) capture(plan.cancelRequest()).requireSuccess("Cancel owned SSH case");
            for (var future : running) PlatformTestUtil.waitForFuture(future, 20_000);
            String script = "test \"$(cat " + q(root + "/owner") + ")\" = " + q(rootOwner) + " || exit 125\n"
                    + "test \"$(cat " + q(base + "/owner") + ")\" = " + q(id) + " || exit 125\n"
                    + "test ! -L " + q(base) + " || exit 125\n"
                    + "resolved=$(realpath -- " + q(base) + ") || exit 125\n"
                    + "test \"$(dirname -- \"$resolved\")\" = \"$(realpath -- " + q(root) + ")\" || exit 125\n"
                    + "test -z \"$(find \"$resolved\" -type l -print -quit)\" || exit 125\n"
                    + "rm -r -- \"$resolved\"\n";
            capture(SshRequest.create(profile, null, script)).requireSuccess("Remove owned SSH case");
        }
    }

    private static String text(JsonObject json, String name) { return json.get(name).getAsString(); }
    private static String q(String value) { return RemoteShellArguments.quote(value); }
}
