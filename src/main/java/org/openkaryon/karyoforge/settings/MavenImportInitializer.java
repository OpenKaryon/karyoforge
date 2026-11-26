package org.openkaryon.karyoforge.settings;

import com.intellij.openapi.project.Project;
import org.jetbrains.idea.maven.project.MavenWorkspaceSettingsComponent;

public final class MavenImportInitializer implements BuildImportInitializer {
    @Override
    public void initialize(Project project) {
        // Loading this component migrates Maven's legacy auto-import setting.
        MavenWorkspaceSettingsComponent.getInstance(project);
    }
}
