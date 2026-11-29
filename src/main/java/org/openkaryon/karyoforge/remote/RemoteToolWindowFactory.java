package org.openkaryon.karyoforge.remote;

import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.content.ContentFactory;
import org.jetbrains.annotations.NotNull;

public final class RemoteToolWindowFactory implements ToolWindowFactory, DumbAware {
    public static final String ID = "KaryoForge Remote";

    @Override public boolean shouldBeAvailable(@NotNull Project project) {
        return org.openkaryon.karyoforge.usage.UsageUi.windowAvailable(project, org.openkaryon.karyoforge.usage.UsageCatalog.Capability.REMOTE_HPC);
    }
    @Override public void init(@NotNull ToolWindow window) { org.openkaryon.karyoforge.usage.UsageUi.getInstance(window.getProject()).requestRefresh(); }
    @Override public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow window) {
        var panel = new RemoteToolWindowPanel(project);
        var content = ContentFactory.getInstance().createContent(panel, "SSH tools", false);
        content.setDisposer(panel);
        window.getContentManager().addContent(content);
        var jobs = new SlurmJobsPanel(project);
        var history = ContentFactory.getInstance().createContent(jobs, "Slurm jobs", false);
        history.setDisposer(jobs);
        window.getContentManager().addContent(history);
    }
}
