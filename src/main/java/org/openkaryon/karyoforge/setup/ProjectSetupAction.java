package org.openkaryon.karyoforge.setup;

import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.project.DumbAwareAction;
import org.jetbrains.annotations.NotNull;

public final class ProjectSetupAction extends DumbAwareAction {
    public static final String ID = "org.openkaryon.karyoforge.setup.project";
    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }
    @Override public void update(@NotNull AnActionEvent event) {
        var project = event.getProject(); event.getPresentation().setEnabledAndVisible(project != null && !project.isDisposed() && project.getBasePath() != null);
    }
    @Override public void actionPerformed(@NotNull AnActionEvent event) {
        var project = event.getProject(); if (project != null && !project.isDisposed()) ProjectSetupLauncher.open(project);
    }
}
