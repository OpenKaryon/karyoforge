package org.openkaryon.karyoforge.usage;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAwareAction;
import org.jetbrains.annotations.NotNull;

public class ChangeUsageAction extends DumbAwareAction {
    private final boolean projectOnly;
    public ChangeUsageAction() { this(false); }
    private ChangeUsageAction(boolean projectOnly) { this.projectOnly = projectOnly; }
    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }
    @Override public void update(@NotNull AnActionEvent event) {
        var project = event.getProject();
        event.getPresentation().setEnabledAndVisible(!projectOnly || project != null && !project.isDisposed() && !project.isDefault());
    }
    @Override public void actionPerformed(@NotNull AnActionEvent event) {
        var project = event.getProject(); if (projectOnly && (project == null || project.isDisposed() || project.isDefault())) return;
        UsageOnboarding.open(project, projectOnly);
    }
    public static final class Local extends ChangeUsageAction { public Local() { super(true); } }
}
