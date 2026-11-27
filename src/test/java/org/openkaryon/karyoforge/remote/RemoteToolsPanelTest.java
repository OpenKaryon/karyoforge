package org.openkaryon.karyoforge.remote;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JTextField;
import java.awt.Component;
import java.awt.Container;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.util.Arrays;
import java.util.UUID;

public final class RemoteToolsPanelTest extends BasePlatformTestCase {
    private RemoteHosts.Snapshot original;

    @Override protected void setUp() throws Exception {
        super.setUp();
        original = RemoteHosts.getInstance().getState();
    }

    @Override protected void tearDown() throws Exception {
        try { RemoteHosts.getInstance().loadState(original); }
        finally { super.tearDown(); }
    }

    public void testOpeningSelectingReloadingAndRemovingProfilesNeverConnects() throws Exception {
        try (var listener = new ServerSocket(0)) {
            listener.setSoTimeout(150);
            install(listener.getLocalPort());
            var panel = panel();
            assertNull(component(panel, "remoteHostProfile", JComboBox.class).getSelectedItem());
            assertFalse(component(panel, "remoteRunSsh", JButton.class).isEnabled());
            component(panel, "remoteHostProfile", JComboBox.class).setSelectedIndex(0);
            assertEquals("/remote/study", component(panel, "remoteWorkingDirectory", JTextField.class).getText());
            component(panel, "remoteWorkingDirectory", JTextField.class).setText("/remote/explicit directory");
            component(panel, "remoteReloadProfiles", JButton.class).doClick();
            assertEquals("/remote/explicit directory", component(panel, "remoteWorkingDirectory", JTextField.class).getText());
            assertNotNull(component(panel, "remoteHostProfile", JComboBox.class).getSelectedItem());
            install(listener.getLocalPort());
            component(panel, "remoteReloadProfiles", JButton.class).doClick();
            assertNull("A removed selection must not fall back to another host",
                    component(panel, "remoteHostProfile", JComboBox.class).getSelectedItem());
            assertEquals("", component(panel, "remoteWorkingDirectory", JTextField.class).getText());
            assertNull(panel.activeProcess());
            assertThrows(SocketTimeoutException.class, listener::accept);
        }
    }

    public void testInvalidCommandsAndRemoteDirectoriesFailBeforeStartingSsh() throws Exception {
        try (var listener = new ServerSocket(0)) {
            listener.setSoTimeout(150);
            install(listener.getLocalPort());
            var panel = panel();
            component(panel, "remoteHostProfile", JComboBox.class).setSelectedIndex(0);
            component(panel, "remoteCommand", JTextField.class).setText("");
            component(panel, "remoteRunSsh", JButton.class).doClick();
            assertTrue(component(panel, "remoteStatus", JLabel.class).getText().contains("executable"));
            component(panel, "remoteCommand", JTextField.class).setText("python3 --version");
            component(panel, "remoteWorkingDirectory", JTextField.class).setText("relative/path");
            component(panel, "remoteRunSsh", JButton.class).doClick();
            assertTrue(component(panel, "remoteStatus", JLabel.class).getText().contains("absolute POSIX"));
            assertNull(panel.activeProcess());
            assertThrows(SocketTimeoutException.class, listener::accept);
        }
    }

    public void testUntrustedProjectsCannotRunRemoteCommandsOrProbes() throws Exception {
        try (var listener = new ServerSocket(0)) {
            listener.setSoTimeout(150);
            install(listener.getLocalPort());
            var panel = panel();
            component(panel, "remoteHostProfile", JComboBox.class).setSelectedIndex(0);
            boolean trusted = TrustedProjects.isProjectTrusted(getProject());
            try {
                TrustedProjects.setProjectTrusted(getProject(), false);
                for (String name : new String[]{"remoteRunSsh", "remoteProbePython", "remoteProbeR"}) {
                    component(panel, name, JButton.class).doClick();
                    assertTrue(component(panel, "remoteStatus", JLabel.class).getText().contains("Trust this project"));
                    assertNull(panel.activeProcess());
                }
            } finally { TrustedProjects.setProjectTrusted(getProject(), trusted); }
            assertThrows(SocketTimeoutException.class, listener::accept);
        }
    }

    public void testTheWorkflowMenuContainsTheRegisteredRemoteAction() {
        var action = ActionManager.getInstance().getAction("org.openkaryon.karyoforge.remote.open");
        assertTrue(action instanceof OpenRemoteToolsAction);
        var group = (ActionGroup) ActionManager.getInstance().getAction("org.openkaryon.karyoforge.tools");
        assertTrue(Arrays.asList(group.getChildren(null)).contains(action));
    }

    private RemoteToolWindowPanel panel() {
        var panel = new RemoteToolWindowPanel(getProject());
        Disposer.register(getTestRootDisposable(), panel);
        return panel;
    }

    private void install(int port) {
        var state = new RemoteHosts.Snapshot();
        var entry = new RemoteHosts.Entry();
        entry.id = UUID.randomUUID().toString();
        entry.name = "Owned panel host";
        entry.host = "127.0.0.1";
        entry.port = port;
        entry.user = "fixture";
        entry.workingDirectory = "/remote/study";
        state.entries.add(entry);
        RemoteHosts.getInstance().loadState(state);
    }

    static <T extends Component> T component(Container root, String name, Class<T> type) {
        for (var child : root.getComponents()) {
            if (name.equals(child.getName())) return type.cast(child);
            if (child instanceof Container nested) {
                T found = find(nested, name, type);
                if (found != null) return found;
            }
        }
        throw new AssertionError("Missing remote UI component: " + name);
    }

    private static <T extends Component> T find(Container root, String name, Class<T> type) {
        for (var child : root.getComponents()) {
            if (name.equals(child.getName())) return type.cast(child);
            if (child instanceof Container nested) {
                T found = find(nested, name, type);
                if (found != null) return found;
            }
        }
        return null;
    }
}
