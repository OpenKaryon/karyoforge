package org.openkaryon.karyoforge.settings;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.project.ProjectManager;
import org.jetbrains.annotations.NotNull;

@Service(Service.Level.APP)
@State(name = "org.openkaryon.karyoforge.buildImports", storages = @Storage("karyoforge-build-imports.xml"))
public final class BuildImportPreferences implements PersistentStateComponent<BuildImportPreferences.Snapshot> {
    private volatile boolean requireExplicitImport = true;

    static BuildImportPreferences getInstance() {
        return ApplicationManager.getApplication().getService(BuildImportPreferences.class);
    }

    boolean requiresExplicitImport() {
        return requireExplicitImport;
    }

    void apply(boolean enabled) {
        requireExplicitImport = enabled;
        for (var project : ProjectManager.getInstance().getOpenProjects()) {
            if (!project.isDisposed()) {
                project.getService(ProjectBuildImportDefaults.class).apply();
            }
        }
    }

    @Override
    public @NotNull Snapshot getState() {
        var snapshot = new Snapshot();
        snapshot.requireExplicitImport = requireExplicitImport;
        return snapshot;
    }

    @Override
    public void loadState(@NotNull Snapshot snapshot) {
        requireExplicitImport = snapshot.requireExplicitImport;
    }

    public static final class Snapshot {
        public boolean requireExplicitImport = true;
    }
}
