package org.openkaryon.karyoforge.settings;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManagerListener;
import org.jetbrains.annotations.NotNull;

public final class BuildImportProjectListener implements ProjectManagerListener {
    // On the pinned platform this callback runs before concurrent build auto-link activities.
    @Override
    @SuppressWarnings("removal")
    public void projectOpened(@NotNull Project project) {
        if (!project.isDefault() && !project.isDisposed()) {
            project.getService(ProjectBuildImportDefaults.class).apply();
        }
    }
}
