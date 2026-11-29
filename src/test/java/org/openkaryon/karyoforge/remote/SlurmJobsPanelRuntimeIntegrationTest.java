package org.openkaryon.karyoforge.remote;

import com.intellij.execution.configuration.EnvironmentVariablesComponent;
import com.intellij.execution.process.CapturingProcessAdapter;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.util.xmlb.XmlSerializer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JTable;
import javax.swing.JTextField;
import java.util.List;
import java.util.Map;
import static org.openkaryon.karyoforge.remote.RemoteToolsPanelTest.component;

public final class SlurmJobsPanelRuntimeIntegrationTest extends BasePlatformTestCase {
    private RemoteHosts.Snapshot originalHosts;
    private org.jdom.Element originalUsage;
    private SlurmJobService.Snapshot originalJobs;

    @Override protected void setUp() throws Exception {
        super.setUp();
        originalUsage = org.openkaryon.karyoforge.usage.ApplicationUsagePreferences.getInstance().getState();
        originalHosts = RemoteHosts.getInstance().getState();
        originalJobs = SlurmJobService.getInstance(getProject()).getState();
        SlurmJobService.getInstance(getProject()).loadState(new SlurmJobService.Snapshot());
    }

    @Override protected void tearDown() throws Exception {
        try {
            RemoteHosts.getInstance().loadState(originalHosts);
            SlurmJobService.getInstance(getProject()).loadState(originalJobs);
        }         finally {
            org.openkaryon.karyoforge.usage.ApplicationUsagePreferences.getInstance().loadState(originalUsage);
            super.tearDown();
        }
    }

    public void testSubmissionAndHistoricalLogsKeepTheOriginalHostAfterProfilesAreRemoved() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            fixture.write("panel-batch.py", """
                    import os,sys,time
                    from pathlib import Path
                    time.sleep(0.3)
                    assert sys.argv[1:]==['two words','','literal;$()']
                    assert os.environ['OPENKARYON_PANEL']=="quoted',=value\\nsecond line"
                    assert os.environ['PATH']=='/usr/bin:/bin'
                    Path('panel-result').write_text('owned panel batch')
                    print('panel scheduler stdout',flush=True)
                    print('panel scheduler stderr',file=sys.stderr,flush=True)
                    sys.exit(7)
                    """);
            var panel = panel(fixture);
            component(panel, "slurmHostProfile", JComboBox.class).setSelectedIndex(0);
            component(panel, "slurmCommand", JTextField.class).setText("python3 -u panel-batch.py \"two words\" \"\" \"literal;$()\"");
            component(panel, "slurmSubmitPartition", JTextField.class).setText("compute");
            component(panel, "slurmSubmitTime", JTextField.class).setText("00:01:00");
            component(panel, "slurmSubmitMemory", JTextField.class).setText("16M");
            component(panel, "slurmSubmitLogs", JTextField.class).setText("logs %|panel");
            var environment = component(panel, "slurmEnvironment", EnvironmentVariablesComponent.class);
            environment.setPassParentEnvs(false);
            environment.setEnvs(Map.of("OPENKARYON_PANEL", "quoted',=value\nsecond line"));
            component(panel, "slurmSubmit", JButton.class).doClick();
            var handler = panel.activeProcess();
            assertNotNull(component(panel, "slurmJobsStatus", JLabel.class).getText(), handler);
            fixture.track(handler);
            var output = new CapturingProcessAdapter();
            handler.addProcessListener(output);
            assertFalse(component(panel, "slurmSubmit", JButton.class).isEnabled());
            component(panel, "slurmSubmit", JButton.class).doClick();
            assertSame(handler, panel.activeProcess());
            PlatformTestUtil.waitWithEventsDispatching("The panel's actual batch finishes", handler::isProcessTerminated, 55);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            assertEquals(output.getOutput().getStderr(), 7, handler.getExitCode().intValue());
            assertTrue(output.getOutput().getStdout().contains("panel scheduler stdout"));
            assertTrue(output.getOutput().getStderr().contains("panel scheduler stderr"));
            assertEquals("owned panel batch", fixture.read("panel-result"));
            panel.reloadJobs();
            component(panel, "slurmJobsTable", JTable.class).setRowSelectionInterval(0, 0);
            RemoteHosts.getInstance().loadState(new RemoteHosts.Snapshot());
            component(panel, "slurmReloadProfiles", JButton.class).doClick();
            assertNull(component(panel, "slurmHostProfile", JComboBox.class).getSelectedItem());
            action(panel, "slurmReadLogs");
            assertTrue(component(panel, "slurmJobsStatus", JLabel.class).getText().contains("last 200 lines"));
            action(panel, "slurmRefresh");
            var saved = SlurmJobService.getInstance(getProject()).receipts().getFirst();
            assertEquals(fixture.profile(), saved.profile());
            assertEquals("FAILED", saved.state());
            assertEquals(Integer.valueOf(7), saved.exitCode());
        }
    }

    public void testSortedHistoryCancellationDoesNotStopAnIndependentSubmission() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            var owned = waiting(fixture, "cancel selected");
            var independent = waiting(fixture, "retain independent");
            var panel = panel(fixture);
            var table = component(panel, "slurmJobsTable", JTable.class);
            table.getRowSorter().toggleSortOrder(0);
            table.getRowSorter().toggleSortOrder(0);
            select(table, owned.getUserData(SlurmProcessHandler.TOKEN));
            action(panel, "slurmCancel");
            PlatformTestUtil.waitWithEventsDispatching("The selected scheduler job ends", owned::isProcessTerminated, 35);
            assertEquals(Boolean.TRUE, owned.getUserData(SlurmProcessHandler.REMOTE_TERMINAL).get());
            assertTrue(owned.getExitCode().intValue() != 0);
            assertFalse(independent.isProcessTerminated());
            var service = SlurmJobService.getInstance(getProject());
            var other = service.receipts().stream().filter(r -> r.token().equals(independent.getUserData(SlurmProcessHandler.TOKEN))).findFirst().orElseThrow();
            var live = PlatformTestUtil.waitForFuture(AppExecutorUtil.getAppExecutorService().submit(() -> service.refresh(other, null)), 30_000);
            assertEquals("RUNNING", live.state());
            independent.requestCancellation();
            PlatformTestUtil.waitWithEventsDispatching("The independent test submission is reclaimed", independent::isProcessTerminated, 35);
        }
    }

    public void testExplicitRefreshRecoversPersistedHistoryWithoutSubmittingAgain() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            fixture.write("once.py", "from pathlib import Path\np=Path('panel-once')\np.write_text(str(int(p.read_text())+1) if p.exists() else '1')\n");
            var plan = SlurmExecutionPlan.create(fixture.profile(), null, fixture.directory(), List.of("python3", "once.py"),
                    Map.of(), true, new SlurmOptions("owned history recovery", "compute", "00:01:00", 1, "", ""));
            SshFixtureSupport.capture(plan.submitRequest()).requireSuccess("Create the original server submission");
            var service = SlurmJobService.getInstance(getProject());
            service.record(plan.receipt());
            service.loadState(XmlSerializer.deserialize(XmlSerializer.serialize(service.getState()), SlurmJobService.Snapshot.class));
            var panel = panel(fixture);
            var table = component(panel, "slurmJobsTable", JTable.class);
            select(table, plan.receipt().token());
            assertEquals("", table.getValueAt(table.getSelectedRow(), 0));
            long deadline = System.nanoTime() + java.time.Duration.ofSeconds(35).toNanos();
            while (System.nanoTime() < deadline) {
                action(panel, "slurmRefresh");
                var saved = service.receipts().getFirst();
                if (!saved.jobId().isEmpty() && saved.job().terminal()) break;
            }
            var result = service.receipts().getFirst();
            assertFalse(result.jobId().isEmpty());
            assertEquals("COMPLETED", result.state());
            assertEquals(Integer.valueOf(0), result.exitCode());
            assertEquals("1", fixture.read("panel-once"));
            assertNull(panel.activeProcess());
        }
    }

    public void testStopAndPanelDisposalConfirmCancellationOfOwnedBatches() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            fixture.write("panel-wait.py", "import time;print('owned panel waiting',flush=True);time.sleep(120)\n");
            for (boolean dispose : List.of(false, true)) {
                var panel = panel(fixture);
                component(panel, "slurmHostProfile", JComboBox.class).setSelectedIndex(0);
                component(panel, "slurmCommand", JTextField.class).setText("python3 -u panel-wait.py");
                component(panel, "slurmSubmitPartition", JTextField.class).setText("compute");
                component(panel, "slurmSubmitTime", JTextField.class).setText("00:01:00");
                component(panel, "slurmSubmit", JButton.class).doClick();
                var handler = panel.activeProcess();
                assertNotNull(component(panel, "slurmJobsStatus", JLabel.class).getText(), handler);
                fixture.track(handler);
                var capture = new CapturingProcessAdapter();
                handler.addProcessListener(capture);
                PlatformTestUtil.waitWithEventsDispatching("The owned panel batch starts", () -> handler.isProcessTerminated()
                        || capture.getOutput().getStdout().contains("owned panel waiting"), 35);
                assertFalse(capture.getOutput().getStderr(), handler.isProcessTerminated());
            var usage = org.openkaryon.karyoforge.usage.ApplicationUsagePreferences.getInstance();
            usage.finish(usage.snapshot().revision(), new org.openkaryon.karyoforge.usage.UsageSelection(
                    java.util.Set.of("everyday"), java.util.Set.of(), java.util.Set.of(), java.util.Map.of("remote-hpc", false)));
            assertTrue(org.openkaryon.karyoforge.usage.UsageUi.getInstance(getProject()).activeCapabilities()
                    .contains(org.openkaryon.karyoforge.usage.UsageCatalog.Capability.REMOTE_HPC));
            assertTrue(org.openkaryon.karyoforge.usage.UsageUi.visible(getProject(),
                    org.openkaryon.karyoforge.usage.UsageCatalog.Capability.REMOTE_HPC, null));
                if (dispose) Disposer.dispose(panel);
                else component(panel, "slurmStop", JButton.class).doClick();
                PlatformTestUtil.waitWithEventsDispatching("The panel confirms remote cancellation", handler::isProcessTerminated, 40);
                assertEquals(capture.getOutput().getStderr(), Boolean.TRUE, handler.getUserData(SlurmProcessHandler.REMOTE_TERMINAL).get());
                assertEquals(130, handler.getExitCode().intValue());
            }
        }
    }

    private void action(SlurmJobsPanel panel, String id) {
        assertTrue(component(panel, id, JButton.class).isEnabled());
        component(panel, id, JButton.class).doClick();
        PlatformTestUtil.waitWithEventsDispatching("The explicit history request completes", () -> !panel.requestBusy(), 55);
    }

    private static void select(JTable table, String token) {
        for (int row = 0; row < table.getRowCount(); row++) {
            if (token.equals(table.getValueAt(row, 5))) { table.setRowSelectionInterval(row, row); return; }
        }
        throw new AssertionError("Missing saved submission " + token);
    }

    private SlurmJobsPanel panel(SshFixtureSupport fixture) {
        var host = new RemoteHosts.Snapshot();
        var receipt = SlurmExecutionPlan.create(fixture.profile(), null, fixture.directory(), List.of("true"), Map.of(), true, SlurmOptions.defaults()).receipt();
        host.entries.add(SlurmJobService.SavedJob.from(receipt).host);
        RemoteHosts.getInstance().loadState(host);
        var panel = new SlurmJobsPanel(getProject());
        Disposer.register(getTestRootDisposable(), panel);
        return panel;
    }

    private SlurmProcessHandler waiting(SshFixtureSupport fixture, String name) {
        var plan = SlurmExecutionPlan.create(fixture.profile(), null, fixture.directory(),
                List.of("python3", "-u", "-c", "import time;print('history job ready',flush=True);time.sleep(120)"), Map.of(), true,
                new SlurmOptions(name, "compute", "00:01:00", 1, "", ""));
        var handler = SlurmProcessHandler.create(getProject(), plan);
        fixture.track(handler);
        var output = new CapturingProcessAdapter();
        handler.addProcessListener(output);
        handler.startNotify();
        PlatformTestUtil.waitWithEventsDispatching("The real history job starts", () -> handler.isProcessTerminated() || output.getOutput().getStdout().contains("history job ready"), 35);
        assertFalse(output.getOutput().getStderr(), handler.isProcessTerminated());
        return handler;
    }
}
