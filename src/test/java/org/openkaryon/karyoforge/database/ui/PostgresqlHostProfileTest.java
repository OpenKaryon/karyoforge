package org.openkaryon.karyoforge.database.ui;

import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.openkaryon.karyoforge.database.core.PostgresqlSource;
import org.openkaryon.karyoforge.database.core.SshForwarding;
import org.openkaryon.karyoforge.remote.RemoteHosts;

import javax.swing.JButton;
import javax.swing.JComboBox;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.Predicate;

public final class PostgresqlHostProfileTest extends BasePlatformTestCase {
    public void testCopyRetainsTargetAndSavedTunnelIgnoresLaterSharedEdits() {
        var base = Path.of(System.getProperty("java.io.tmpdir")).resolve("ssh-profile-test");
        var executable = base.resolve("ssh");
        var identity = base.resolve("identity");
        var trust = base.resolve("known_hosts");
        var existing = new SshForwarding("original.example", 2022, "original", executable, identity, trust,
                "private-db.example", 6543);
        var hosts = RemoteHosts.getInstance();
        var previous = hosts.getState();
        var current = new RemoteHosts.Snapshot();
        var savedHost = new RemoteHosts.Entry();
        savedHost.id = UUID.randomUUID().toString();
        savedHost.name = "Shared lab";
        savedHost.host = "jump.example";
        savedHost.port = 2222;
        savedHost.user = "researcher";
        savedHost.executable = executable.toString();
        savedHost.identity = base.resolve("shared-identity").toString();
        savedHost.knownHosts = base.resolve("shared-known-hosts").toString();
        current.entries.add(savedHost);
        hosts.loadState(current);

        var dialog = new SshForwardingDialog(getProject(), existing);
        try {
            var component = dialog.createCenterPanel();
            var chooser = find(component, JComboBox.class,
                    item -> "Saved SSH host".equals(item.getAccessibleContext().getAccessibleName()));
            var copy = find(component, JButton.class, button -> button.getText().equals("Copy Host Settings"));
            assertNotNull(chooser);
            assertNotNull(copy);
            assertFalse(copy.isEnabled());
            chooser.setSelectedIndex(0);
            assertEquals(existing, dialog.forwarding());
            copy.doClick();
            var copied = dialog.forwarding();
            assertEquals(new SshForwarding("jump.example", 2222, "researcher", executable,
                    Path.of(savedHost.identity), Path.of(savedHost.knownHosts), existing.target(), existing.targetPort()), copied);

            var databases = new DatabaseSources();
            databases.save(null, new PostgresqlSource("Lab", "certificate.example", 5432, "lab", "reader",
                    base.resolve("driver.jar"), false, base.resolve("ca.pem"), copied));
            var restored = new DatabaseSources();
            savedHost.host = "new-jump.example";
            hosts.loadState(current);
            restored.loadState(databases.getState());
            var profile = (PostgresqlSource) restored.profiles().getFirst().source();
            assertEquals(copied, profile.forwarding());
            assertEquals("certificate.example", profile.host());

            savedHost.executable = "ssh";
            savedHost.identity = null;
            hosts.loadState(current);
            var updated = new SshForwardingDialog(getProject(), copied);
            try {
                var updatedComponent = updated.createCenterPanel();
                var newChooser = find(updatedComponent, JComboBox.class,
                        item -> "Saved SSH host".equals(item.getAccessibleContext().getAccessibleName()));
                newChooser.setSelectedIndex(0);
                find(updatedComponent, JButton.class, button -> button.getText().equals("Copy Host Settings")).doClick();
                assertThrows(IllegalArgumentException.class, updated::forwarding);
            } finally {
                updated.close(DialogWrapper.CANCEL_EXIT_CODE);
            }
        } finally {
            dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
            hosts.loadState(previous);
        }
    }

    private static <T extends Component> T find(Component component, Class<T> type, Predicate<T> test) {
        if (type.isInstance(component) && test.test(type.cast(component))) return type.cast(component);
        if (component instanceof Container container) {
            for (var child : container.getComponents()) {
                T result = find(child, type, test);
                if (result != null) return result;
            }
        }
        return null;
    }
}
