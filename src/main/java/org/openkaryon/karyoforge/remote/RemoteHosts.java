package org.openkaryon.karyoforge.remote;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.RoamingType;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

@Service(Service.Level.APP)
@State(name = "org.openkaryon.karyoforge.remote.hosts",
        storages = @Storage(value = "karyoforge-remote-hosts.xml", roamingType = RoamingType.DISABLED))
public final class RemoteHosts implements PersistentStateComponent<RemoteHosts.Snapshot> {
    private List<RemoteHostProfile> profiles = List.of();

    public static RemoteHosts getInstance() {
        return ApplicationManager.getApplication().getService(RemoteHosts.class);
    }

    public synchronized List<RemoteHostProfile> profiles() { return profiles; }

    synchronized boolean replace(List<RemoteHostProfile> original, List<RemoteHostProfile> edited) {
        if (!profiles.equals(original)) return false;
        profiles = List.copyOf(edited);
        return true;
    }

    @Override public synchronized @NotNull Snapshot getState() {
        var state = new Snapshot();
        for (var profile : profiles) {
            var entry = new Entry();
            entry.id = profile.id().toString();
            entry.name = profile.name();
            entry.host = profile.host();
            entry.port = profile.port();
            entry.user = profile.user();
            entry.executable = profile.executable();
            entry.identity = profile.identity() == null ? null : profile.identity().toString();
            entry.knownHosts = profile.knownHosts() == null ? null : profile.knownHosts().toString();
            entry.workingDirectory = profile.workingDirectory();
            state.entries.add(entry);
        }
        return state;
    }

    @Override public synchronized void loadState(@NotNull Snapshot state) {
        var valid = new LinkedHashMap<UUID, RemoteHostProfile>();
        if (state.entries != null) for (var entry : state.entries) {
            if (entry == null || entry.id == null) continue;
            try {
                var id = UUID.fromString(entry.id);
                valid.putIfAbsent(id, new RemoteHostProfile(id, entry.name, entry.host, entry.port, entry.user, entry.executable,
                        pathOrNull(entry.identity), pathOrNull(entry.knownHosts), entry.workingDirectory));
            } catch (IllegalArgumentException invalid) {
                // Keep other valid profiles when a saved entry has invalid fields.
            }
        }
        profiles = List.copyOf(valid.values());
    }

    static Path pathOrNull(String value) { return value == null || value.isBlank() ? null : Path.of(value.strip()); }

    public static final class Snapshot {
        public List<Entry> entries = new ArrayList<>();
    }

    public static final class Entry {
        public String id;
        public String name;
        public String host;
        public int port = 22;
        public String user;
        public String executable = "ssh";
        public String identity;
        public String knownHosts;
        public String workingDirectory = "/";
    }
}
