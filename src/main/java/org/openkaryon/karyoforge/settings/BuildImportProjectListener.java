package org.openkaryon.karyoforge.settings;

import com.intellij.ide.AppLifecycleListener;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.project.ProjectManagerListener;
import org.jetbrains.annotations.NotNull;

public final class BuildImportProjectListener implements ProjectManagerListener, AppLifecycleListener {
    // On the pinned platform this callback runs before concurrent build auto-link activities.
    @Override
    @SuppressWarnings("removal")
    public void projectOpened(@NotNull Project project) {
        if (!project.isDefault() && !project.isDisposed()) {
            project.getService(ProjectBuildImportDefaults.class).apply();
        }
    }

    @Override
    public void projectClosingBeforeSave(@NotNull Project project) {
        var defaults = project.getServiceIfCreated(ProjectBuildImportDefaults.class);
        if (defaults != null) defaults.restoreBeforeSave();
    }

    // Exiting the application saves all projects before closing the individual windows.
    @Override
    public void beforeAppWillBeClosed(boolean isRestart) {
        for (var project : ProjectManager.getInstance().getOpenProjects()) {
            if (!project.isDisposed()) projectClosingBeforeSave(project);
        }
    }
}
