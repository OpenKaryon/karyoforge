package org.openkaryon.karyoforge.settings;

import com.intellij.ide.file.BatchFileChangeListener;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.components.StoragePathMacros;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectTracker;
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

    void apply() {
        apply(BuildImportPreferences.getInstance().requiresExplicitImport());
    }

    synchronized void restoreBeforeSave() {
        if (previousAutoLink == null && previousAutoReload == null) return;
        var application = ApplicationManager.getApplication();
        var linking = ExternalSystemUnlinkedProjectSettings.getInstance(project);
        var tracking = ExternalSystemProjectTrackerSettings.getInstance(project);
        boolean restoreLink = Boolean.TRUE.equals(previousAutoLink) && !linking.isEnabledAutoLink();
        boolean restoreReload = previousAutoReload != null && previousAutoReload != AutoReloadType.NONE
                && tracking.getAutoReloadType() == AutoReloadType.NONE;
        var savedReload = previousAutoReload;
        // Restoring ALL can immediately run a pending import. Keep the tracker
        // suspended through the modal save, without changing global registry flags.
        var batch = restoreReload && project.getServiceIfCreated(ExternalSystemProjectTracker.class) != null
                ? application.getMessageBus().syncPublisher(BatchFileChangeListener.TOPIC) : null;
        if (batch != null) batch.batchChangeStarted(project, "Saving build import settings");
        try {
            apply(false);
        } finally {
            // A failed save can leave the project open. Reinstate only settings
            // we changed, before pending work is allowed to resume.
            application.invokeLater(() -> {
                try {
                    if (project.isOpen() && !project.isDisposed() && !application.isExitInProgress()) {
                        resumeAfterCancelledClose(restoreLink, restoreReload ? savedReload : null);
                    }
                } finally {
                    if (batch != null) batch.batchChangeCompleted(project);
                }
            }, ModalityState.nonModal());
        }
    }

    private synchronized void resumeAfterCancelledClose(boolean link, AutoReloadType reload) {
        if (!BuildImportPreferences.getInstance().requiresExplicitImport()) return;
        var linking = ExternalSystemUnlinkedProjectSettings.getInstance(project);
        var tracking = ExternalSystemProjectTrackerSettings.getInstance(project);
        if (link && linking.isEnabledAutoLink()) {
            previousAutoLink = true;
            linking.setEnabledAutoLink(false);
        }
        if (reload != null && tracking.getAutoReloadType() == reload) {
            previousAutoReload = reload;
            tracking.setAutoReloadType(AutoReloadType.NONE);
        }
    }

    private synchronized void apply(boolean enabled) {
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
