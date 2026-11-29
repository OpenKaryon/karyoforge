package org.openkaryon.karyoforge.remote;

import com.intellij.execution.configuration.EnvironmentVariablesComponent;
import com.intellij.execution.process.CapturingProcessAdapter;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JTextField;
import java.util.Map;
import static org.openkaryon.karyoforge.remote.RemoteToolsPanelTest.component;

public final class RemoteToolsRuntimeIntegrationTest extends BasePlatformTestCase {
    private RemoteHosts.Snapshot original;
    private org.jdom.Element originalUsage;

    @Override protected void setUp() throws Exception {
        super.setUp();
        originalUsage = org.openkaryon.karyoforge.usage.ApplicationUsagePreferences.getInstance().getState();
        original = RemoteHosts.getInstance().getState();
    }

    @Override protected void tearDown() throws Exception {
        try { RemoteHosts.getInstance().loadState(original); }
                finally {
            org.openkaryon.karyoforge.usage.ApplicationUsagePreferences.getInstance().loadState(originalUsage);
            super.tearDown();
        }
    }

    public void testThePanelRunsLiteralArgumentsAndVariablesWithRemoteOutputAndExitStatus() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            fixture.write("panel-probe.py", """
                    import os,sys,time
                    from pathlib import Path
                    time.sleep(0.5)
                    assert sys.argv[1:]==['two words','','literal;$()']
                    assert os.environ['OPENKARYON_PANEL']=="quote',=value\\nsecond line", repr(os.environ['OPENKARYON_PANEL'])
                    assert os.environ['PATH']=='/usr/bin:/bin'
                    Path('panel-result.txt').write_text('native remote panel result')
                    print('panel stdout',flush=True)
                    print('panel stderr',file=sys.stderr,flush=True)
                    sys.exit(7)
                    """);
            var panel = panel(fixture);
            component(panel, "remoteCommand", JTextField.class).setText("python3 -u panel-probe.py \"two words\" \"\" \"literal;$()\"");
            var environment = component(panel, "remoteEnvironment", EnvironmentVariablesComponent.class);
            environment.setEnvs(Map.of("OPENKARYON_PANEL", "quote',=value\nsecond line"));
            environment.setPassParentEnvs(false);
            assertEquals("quote\',=value\nsecond line", environment.getEnvs().get("OPENKARYON_PANEL"));
            var capture = start(panel, "remoteRunSsh", fixture);
            await(panel, capture, 35);
            assertEquals(capture.getOutput().getStderr(), 7, panel.activeProcess().getExitCode().intValue());
            assertTrue(capture.getOutput().getStdout().contains("panel stdout"));
            assertTrue(capture.getOutput().getStderr().contains("panel stderr"));
            assertEquals("native remote panel result", fixture.read("panel-result.txt"));
            assertTrue(component(panel, "remoteStatus", JLabel.class).getText().contains("exit code 7"));
        }
    }

    public void testThePythonButtonReportsTheActualRemoteInterpreter() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            var panel = panel(fixture);
            var capture = start(panel, "remoteProbePython", fixture);
            await(panel, capture, 35);
            assertEquals(capture.getOutput().getStderr(), 0, panel.activeProcess().getExitCode().intValue());
            String text = capture.getOutput().getStdout();
            assertTrue(text, text.contains("Executable: /"));
            assertTrue(text, text.contains("Version: 3."));
            assertTrue(text, text.contains("Prefix: /"));
            assertFalse(text.contains("C:\\"));
        }
    }

    public void testTheRButtonReportsTheActualRemoteInstallationAndVersion() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            var panel = panel(fixture);
            var capture = start(panel, "remoteProbeR", fixture);
            await(panel, capture, 35);
            assertEquals(capture.getOutput().getStderr(), 0, panel.activeProcess().getExitCode().intValue());
            String text = capture.getOutput().getStdout();
            assertTrue(text, text.contains("Home: /"));
            assertTrue(text, text.contains("Version: R version "));
            var installed = fixture.command("Rscript --version\n");
            installed.requireSuccess("Independently read the installed R version");
            String version = installed.stdout().text() + installed.stderr().text();
            var match = java.util.regex.Pattern.compile("R version ([0-9.]+)").matcher(text);
            assertTrue(text, match.find());
            assertTrue(version, version.contains(match.group(1)));
        }
    }

    public void testStopEndsThePanelExecutionAndRestoresItsActionButtons() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            var panel = waitingPanel(fixture);
            var capture = start(panel, "remoteRunSsh", fixture);
            ready(panel, capture);
            assertFalse(component(panel, "remoteRunSsh", JButton.class).isEnabled());
            assertFalse(component(panel, "remoteProbePython", JButton.class).isEnabled());
            var usage = org.openkaryon.karyoforge.usage.ApplicationUsagePreferences.getInstance();
            usage.finish(usage.snapshot().revision(), new org.openkaryon.karyoforge.usage.UsageSelection(
                    java.util.Set.of("everyday"), java.util.Set.of(), java.util.Set.of(), java.util.Map.of("remote-hpc", false)));
            assertTrue(org.openkaryon.karyoforge.usage.UsageUi.getInstance(getProject()).activeCapabilities()
                    .contains(org.openkaryon.karyoforge.usage.UsageCatalog.Capability.REMOTE_HPC));
            assertTrue(org.openkaryon.karyoforge.usage.UsageUi.visible(getProject(),
                    org.openkaryon.karyoforge.usage.UsageCatalog.Capability.REMOTE_HPC, null));
            assertTrue(component(panel, "remoteStop", JButton.class).isEnabled());
            var active = panel.activeProcess();
            component(panel, "remoteRunSsh", JButton.class).doClick();
            assertSame(active, panel.activeProcess());
            component(panel, "remoteStop", JButton.class).doClick();
            await(panel, capture, 35);
            assertEquals(130, active.getExitCode().intValue());
            assertTrue(component(panel, "remoteRunSsh", JButton.class).isEnabled());
            assertFalse(component(panel, "remoteStop", JButton.class).isEnabled());
        }
    }

    public void testClosingThePanelCancelsItsOwnedRemoteExecution() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            var panel = waitingPanel(fixture);
            var capture = start(panel, "remoteRunSsh", fixture);
            ready(panel, capture);
            Disposer.dispose(panel);
            await(panel, capture, 35);
            assertEquals(130, panel.activeProcess().getExitCode().intValue());
        }
    }

    public void testAHangingInterpreterProbeIsCancelledAfterItsDeadline() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            var panel = panel(fixture);
            component(panel, "remotePythonCommand", JTextField.class).setText(
                    "python3 -u -c \"import time;print('probe waiting',flush=True);time.sleep(120)\"");
            long before = System.nanoTime();
            var capture = start(panel, "remoteProbePython", fixture);
            PlatformTestUtil.waitWithEventsDispatching("The actual interpreter probe starts",
                    () -> capture.getOutput().getStdout().contains("probe waiting") || panel.activeProcess().isProcessTerminated(), 25);
            assertFalse(capture.getOutput().getStderr(), panel.activeProcess().isProcessTerminated());
            await(panel, capture, 45);
            long seconds = java.util.concurrent.TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - before);
            assertTrue("A normal probe must get its thirty-second allowance: " + seconds, seconds >= 28 && seconds < 50);
            assertEquals(130, panel.activeProcess().getExitCode().intValue());
        }
    }

    private RemoteToolWindowPanel waitingPanel(SshFixtureSupport fixture) throws Exception {
        fixture.write("panel-wait.py", "import time;print('panel ready',flush=True);time.sleep(120)\n");
        var panel = panel(fixture);
        component(panel, "remoteCommand", JTextField.class).setText("python3 -u panel-wait.py");
        return panel;
    }

    private void ready(RemoteToolWindowPanel panel, CapturingProcessAdapter capture) {
        PlatformTestUtil.waitWithEventsDispatching("The remote console command starts",
                () -> capture.getOutput().getStdout().contains("panel ready") || panel.activeProcess().isProcessTerminated(), 25);
        assertFalse(capture.getOutput().getStderr(), panel.activeProcess().isProcessTerminated());
    }

    private CapturingProcessAdapter start(RemoteToolWindowPanel panel, String name, SshFixtureSupport fixture) {
        component(panel, name, JButton.class).doClick();
        assertNotNull(component(panel, "remoteStatus", JLabel.class).getText(), panel.activeProcess());
        fixture.track(panel.activeProcess());
        var capture = new CapturingProcessAdapter();
        panel.activeProcess().addProcessListener(capture);
        return capture;
    }

    private void await(RemoteToolWindowPanel panel, CapturingProcessAdapter capture, int seconds) throws Exception {
        PlatformTestUtil.waitWithEventsDispatching("The remote panel execution terminates",
                panel.activeProcess()::isProcessTerminated, seconds);
        assertEquals(capture.getOutput().getStderr(), Boolean.TRUE,
                panel.activeProcess().getUserData(ManagedSshProcessHandler.REMOTE_CLEANUP).get());
        Long pid = panel.activeProcess().getUserData(ManagedSshProcessHandler.TRANSPORT_PID);
        assertNotNull(pid);
        assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
    }

    private RemoteToolWindowPanel panel(SshFixtureSupport fixture) {
        var profile = fixture.profile();
        var state = new RemoteHosts.Snapshot();
        var entry = new RemoteHosts.Entry();
        entry.id = profile.id().toString(); entry.name = profile.name(); entry.host = profile.host(); entry.port = profile.port();
        entry.user = profile.user(); entry.executable = profile.executable(); entry.identity = profile.identity().toString();
        entry.knownHosts = profile.knownHosts().toString(); entry.workingDirectory = profile.workingDirectory();
        state.entries.add(entry);
        RemoteHosts.getInstance().loadState(state);
        var panel = new RemoteToolWindowPanel(getProject());
        Disposer.register(getTestRootDisposable(), panel);
        component(panel, "remoteHostProfile", JComboBox.class).setSelectedIndex(0);
        return panel;
    }
}
