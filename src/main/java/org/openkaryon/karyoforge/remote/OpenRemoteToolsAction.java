package org.openkaryon.karyoforge.remote;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.wm.ToolWindowManager;
import org.jetbrains.annotations.NotNull;

public final class OpenRemoteToolsAction extends DumbAwareAction {
    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }

    @Override public void update(@NotNull AnActionEvent event) {
        var project = event.getProject();
        event.getPresentation().setEnabledAndVisible(project != null && !project.isDisposed() && org.openkaryon.karyoforge.usage.UsageActions.allowed(event, org.openkaryon.karyoforge.usage.UsageCatalog.Capability.REMOTE_HPC));
    }

    @Override public void actionPerformed(@NotNull AnActionEvent event) {
        var project = event.getProject();
        if (project == null || project.isDisposed() || !org.openkaryon.karyoforge.usage.UsageActions.allowed(event, org.openkaryon.karyoforge.usage.UsageCatalog.Capability.REMOTE_HPC)) return;
        var window = ToolWindowManager.getInstance(project).getToolWindow(RemoteToolWindowFactory.ID);
        if (window != null) { window.setAvailable(true); window.activate(null); }
    }
}
