package org.openkaryon.karyoforge.remote;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JTable;
import javax.swing.JTextField;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.openkaryon.karyoforge.remote.RemoteToolsPanelTest.component;

public final class SlurmJobsPanelTest extends BasePlatformTestCase {
    private RemoteHosts.Snapshot originalHosts;
    private SlurmJobService.Snapshot originalJobs;

    @Override protected void setUp() throws Exception {
        super.setUp();
        originalHosts = RemoteHosts.getInstance().getState();
        originalJobs = SlurmJobService.getInstance(getProject()).getState();
        SlurmJobService.getInstance(getProject()).loadState(new SlurmJobService.Snapshot());
    }

    @Override protected void tearDown() throws Exception {
        try {
            RemoteHosts.getInstance().loadState(originalHosts);
            SlurmJobService.getInstance(getProject()).loadState(originalJobs);
        } finally { super.tearDown(); }
    }

    public void testOpeningHistoryAndItsTimerDoNotConnectOrChooseAHost() throws Exception {
        try (var listener = new ServerSocket(0)) {
            listener.setSoTimeout(150);
            var host = install(listener.getLocalPort());
            var receipt = saved(host, "81");
            var panel = panel();
            var table = component(panel, "slurmJobsTable", JTable.class);
            assertEquals(1, table.getRowCount());
            assertEquals("81", table.getValueAt(0, 0));
            assertNull(component(panel, "slurmHostProfile", JComboBox.class).getSelectedItem());
            assertFalse(component(panel, "slurmSubmit", JButton.class).isEnabled());
            assertFalse(component(panel, "slurmRefresh", JButton.class).isEnabled());
            table.setRowSelectionInterval(0, 0);
            assertTrue(component(panel, "slurmRefresh", JButton.class).isEnabled());
            long before = System.nanoTime();
            PlatformTestUtil.waitWithEventsDispatching("The local history timer runs", () -> System.nanoTime() - before > 1_600_000_000L, 4);
            assertEquals(receipt.token(), table.getValueAt(0, 5));
            assertNull(panel.activeProcess());
            assertFalse(panel.requestBusy());
            assertThrows(SocketTimeoutException.class, listener::accept);
        }
    }

    public void testReloadRetainsDirectoryAndHistoricalOwnershipAfterAHostIsRemoved() throws Exception {
        try (var listener = new ServerSocket(0)) {
            listener.setSoTimeout(150);
            var host = install(listener.getLocalPort());
            var receipt = saved(host, "81");
            var panel = panel();
            component(panel, "slurmHostProfile", JComboBox.class).setSelectedIndex(0);
            component(panel, "slurmRemoteDirectory", JTextField.class).setText("/remote/explicit study");
            component(panel, "slurmReloadProfiles", JButton.class).doClick();
            assertEquals("/remote/explicit study", component(panel, "slurmRemoteDirectory", JTextField.class).getText());
            var table = component(panel, "slurmJobsTable", JTable.class);
            table.setRowSelectionInterval(0, 0);
            install(listener.getLocalPort());
            component(panel, "slurmReloadProfiles", JButton.class).doClick();
            assertNull(component(panel, "slurmHostProfile", JComboBox.class).getSelectedItem());
            saved(host, "82");
            panel.reloadJobs();
            assertEquals(receipt.token(), table.getValueAt(table.getSelectedRow(), 5));
            assertEquals(host, SlurmJobService.getInstance(getProject()).receipts().getFirst().profile());
            assertTrue(component(panel, "slurmReadLogs", JButton.class).isEnabled());
            assertThrows(SocketTimeoutException.class, listener::accept);
        }
    }

    public void testInvalidSubmissionAndUntrustedHistoryActionsFailBeforeSshStarts() throws Exception {
        try (var listener = new ServerSocket(0)) {
            listener.setSoTimeout(150);
            var host = install(listener.getLocalPort());
            saved(host, "81");
            var panel = panel();
            component(panel, "slurmHostProfile", JComboBox.class).setSelectedIndex(0);
            component(panel, "slurmSubmitCpus", JTextField.class).setText("0");
            component(panel, "slurmSubmit", JButton.class).doClick();
            assertTrue(component(panel, "slurmJobsStatus", JLabel.class).getText().contains("positive"));
            assertNull(panel.activeProcess());
            component(panel, "slurmJobsTable", JTable.class).setRowSelectionInterval(0, 0);
            boolean trusted = TrustedProjects.isProjectTrusted(getProject());
            try {
                TrustedProjects.setProjectTrusted(getProject(), false);
                for (String action : List.of("slurmSubmit", "slurmRefresh", "slurmCancel", "slurmReadLogs")) {
                    component(panel, action, JButton.class).doClick();
                    assertTrue(component(panel, "slurmJobsStatus", JLabel.class).getText().contains("Trust this project"));
                    assertFalse(panel.requestBusy());
                    assertNull(panel.activeProcess());
                }
            } finally { TrustedProjects.setProjectTrusted(getProject(), trusted); }
            assertThrows(SocketTimeoutException.class, listener::accept);
        }
    }

    public void testTheGuiWorkspaceFixtureRestoresHistoryWithoutSelectingAHost() throws Exception {
        var document = com.intellij.openapi.util.JDOMUtil.load(java.nio.file.Path.of("src/uiTest/resources/slurm-workspace.xml"));
        var snapshot = com.intellij.util.xmlb.XmlSerializer.deserialize(document.getChild("component"), SlurmJobService.Snapshot.class);
        var service = SlurmJobService.getInstance(getProject());
        service.loadState(snapshot);
        assertEquals(1, service.receipts().size());
        var receipt = service.receipts().getFirst();
        assertEquals("81", receipt.jobId());
        assertEquals("jobs-fixture.invalid", receipt.profile().host());
        assertEquals("81a215d2-a73a-48e8-8410-05fcb2189211", receipt.token());
        RemoteHosts.getInstance().loadState(new RemoteHosts.Snapshot());
        var panel = panel();
        var table = component(panel, "slurmJobsTable", JTable.class);
        assertEquals("Owned historical batch", table.getValueAt(0, 2));
        assertEquals("UNKNOWN", table.getValueAt(0, 3));
        assertNull(component(panel, "slurmHostProfile", JComboBox.class).getSelectedItem());
        assertFalse(component(panel, "slurmSubmit", JButton.class).isEnabled());
        assertNull(panel.activeProcess());
        assertFalse(panel.requestBusy());
    }

    private SlurmJobsPanel panel() {
        var panel = new SlurmJobsPanel(getProject());
        Disposer.register(getTestRootDisposable(), panel);
        return panel;
    }

    private RemoteHostProfile install(int port) {
        var snapshot = new RemoteHosts.Snapshot();
        var entry = new RemoteHosts.Entry();
        entry.id = UUID.randomUUID().toString(); entry.name = "Owned saved scheduler";
        entry.host = "127.0.0.1"; entry.port = port; entry.user = "fixture"; entry.workingDirectory = "/remote/study";
        snapshot.entries.add(entry);
        RemoteHosts.getInstance().loadState(snapshot);
        return RemoteHosts.getInstance().profiles().getFirst();
    }

    private SlurmReceipt saved(RemoteHostProfile host, String id) {
        var receipt = SlurmExecutionPlan.create(host, null, host.workingDirectory(), List.of("python3", "--version"),
                Map.of(), true, SlurmOptions.defaults()).receipt().withJob(new SlurmJob(id, "", "UNKNOWN", null), "");
        SlurmJobService.getInstance(getProject()).record(receipt);
        return receipt;
    }
}
