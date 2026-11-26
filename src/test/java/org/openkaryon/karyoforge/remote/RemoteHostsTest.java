package org.openkaryon.karyoforge.remote;

import com.intellij.util.xmlb.XmlSerializer;
import org.junit.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class RemoteHostsTest {
    @Test public void preservesOptionalTrustSettingsAndRejectsStaleSettingsEdits() {
        var path = Path.of(System.getProperty("java.io.tmpdir")).resolve("ssh-profile-test");
        var host = new RemoteHostProfile(UUID.randomUUID(), "Lab", "lab_gateway", 2222, "", "ssh",
                path.resolve("identity"), null, "/data/Run files");
        var hosts = new RemoteHosts();
        var empty = hosts.profiles();
        assertTrue(hosts.replace(empty, List.of(host)));
        assertFalse(hosts.replace(empty, List.of()));

        var restored = new RemoteHosts();
        var serialized = XmlSerializer.serialize(hosts.getState());
        var state = XmlSerializer.deserialize(serialized, RemoteHosts.Snapshot.class);
        var rejected = new RemoteHosts.Entry();
        rejected.id = UUID.randomUUID().toString();
        rejected.name = "Broken host";
        rejected.host = "-i";
        state.entries.add(rejected);
        restored.loadState(state);
        assertEquals(List.of(host), restored.profiles());
        assertThrows(UnsupportedOperationException.class, () -> restored.profiles().clear());
    }

    @Test public void hostProfilesAcceptNumericIpv6AndRejectInvalidOperands() {
        var id = UUID.randomUUID();
        var ipv6 = new RemoteHostProfile(id, "Test cluster", "[2001:db8::1]", 22, "tester", "ssh",
                null, null, "/data");
        assertEquals("2001:db8::1", ipv6.host());
        assertThrows(IllegalArgumentException.class, () -> new RemoteHostProfile(id, "Test cluster", "host", 22,
                "tester", "ssh", null, null, "relative/path"));
        assertThrows(IllegalArgumentException.class, () -> new RemoteHostProfile(id, "Test cluster", "-o", 22,
                "tester", "ssh", null, null, "/data"));
        assertThrows(IllegalArgumentException.class, () -> new RemoteHostProfile(id, "Test cluster", "host", 22,
                "tester", "cmd.exe", null, null, "/data"));
    }
}
