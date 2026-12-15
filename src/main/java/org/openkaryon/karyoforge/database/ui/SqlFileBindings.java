package org.openkaryon.karyoforge.database.ui;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.components.StoragePathMacros;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Project-local editor choices. Never put connection details or SQL in a shared file. */
@Service(Service.Level.PROJECT)
@State(name = "KaryoForgeSqlFileBindings", storages = @Storage(StoragePathMacros.WORKSPACE_FILE))
public final class SqlFileBindings implements PersistentStateComponent<SqlFileBindings.Snapshot> {
    private final Map<String, Binding> bindings = new LinkedHashMap<>();

    // Object identity also distinguishes A -> B -> A while an action is pending.
    record Binding(String sourceId) {}

    synchronized Binding find(VirtualFile file) {
        return file == null ? null : bindings.get(file.getUrl());
    }

    synchronized void bind(VirtualFile file, String sourceId) {
        if (sourceId == null) bindings.remove(file.getUrl());
        else bindings.put(file.getUrl(), new Binding(sourceId));
    }

    @Override public synchronized @NotNull Snapshot getState() {
        var result = new Snapshot();
        bindings.forEach((url, binding) -> {
            if (url.startsWith("file://")) result.files.put(url, binding.sourceId());
        });
        return result;
    }

    @Override public synchronized void loadState(@NotNull Snapshot state) {
        bindings.clear();
        if (state.files == null) return;
        state.files.forEach((url, id) -> {
            if (url == null || !url.startsWith("file://") || id == null) return;
            try {
                if (UUID.fromString(id).toString().equals(id)) bindings.put(url, new Binding(id));
            } catch (IllegalArgumentException ignored) {
                // Invalid workspace data must never select a different connection.
            }
        });
    }

    public static final class Snapshot {
        public Map<String, String> files = new LinkedHashMap<>();
    }
}
