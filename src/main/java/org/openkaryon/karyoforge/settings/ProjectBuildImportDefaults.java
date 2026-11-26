package org.openkaryon.karyoforge.settings;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.components.StoragePathMacros;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectTrackerSettings;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectTrackerSettings.AutoReloadType;
import com.intellij.openapi.externalSystem.autolink.ExternalSystemUnlinkedProjectSettings;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

@Service(Service.Level.PROJECT)
@State(name = "KaryoForgeBuildImportDefaults", storages = @Storage(StoragePathMacros.WORKSPACE_FILE))
public final class ProjectBuildImportDefaults implements PersistentStateComponent<ProjectBuildImportDefaults.Snapshot> {
    private final Project project;
    private Boolean previousAutoLink;
    private AutoReloadType previousAutoReload;

    public ProjectBuildImportDefaults(Project project) {
        this.project = project;
    }

    synchronized void apply() {
        boolean enabled = BuildImportPreferences.getInstance().requiresExplicitImport();
        if (!enabled && previousAutoLink == null && previousAutoReload == null) return;

        if (enabled && previousAutoReload == null) {
            for (var initializer : BuildImportInitializer.EP_NAME.getExtensionList()) {
                initializer.initialize(project);
            }
        }

        var linking = ExternalSystemUnlinkedProjectSettings.getInstance(project);
        var tracking = ExternalSystemProjectTrackerSettings.getInstance(project);
        if (enabled) {
            if (previousAutoLink == null) {
                previousAutoLink = linking.isEnabledAutoLink();
                linking.setEnabledAutoLink(false);
            }
            if (previousAutoReload == null) {
                previousAutoReload = tracking.getAutoReloadType();
                tracking.setAutoReloadType(AutoReloadType.NONE);
            }
        } else {
            if (previousAutoLink != null && !linking.isEnabledAutoLink()) {
                linking.setEnabledAutoLink(previousAutoLink);
            }
            if (previousAutoReload != null && tracking.getAutoReloadType() == AutoReloadType.NONE) {
                tracking.setAutoReloadType(previousAutoReload);
            }
            previousAutoLink = null;
            previousAutoReload = null;
        }
    }

    @Override
    public synchronized @NotNull Snapshot getState() {
        var snapshot = new Snapshot();
        snapshot.previousAutoLink = previousAutoLink;
        snapshot.previousAutoReload = previousAutoReload == null ? null : previousAutoReload.name();
        return snapshot;
    }

    @Override
    public synchronized void loadState(@NotNull Snapshot snapshot) {
        previousAutoLink = snapshot.previousAutoLink;
        previousAutoReload = null;
        if (snapshot.previousAutoReload != null) {
            try {
                previousAutoReload = AutoReloadType.valueOf(snapshot.previousAutoReload);
            } catch (IllegalArgumentException ignored) {
                // A value retired by the platform cannot be restored.
            }
        }
    }

    public static final class Snapshot {
        public Boolean previousAutoLink;
        public String previousAutoReload;
    }
}
