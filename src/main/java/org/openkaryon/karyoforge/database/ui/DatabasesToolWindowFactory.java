package org.openkaryon.karyoforge.database.ui;

import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.content.ContentFactory;
import org.jetbrains.annotations.NotNull;

public final class DatabasesToolWindowFactory implements ToolWindowFactory, DumbAware {
    public static final String ID = "KaryoForge Databases";

    @Override public boolean shouldBeAvailable(@NotNull Project project) {
        return org.openkaryon.karyoforge.usage.UsageUi.windowAvailable(project, org.openkaryon.karyoforge.usage.UsageCatalog.Capability.DATABASES);
    }
    @Override public void init(@NotNull ToolWindow window) { org.openkaryon.karyoforge.usage.UsageUi.getInstance(window.getProject()).requestRefresh(); }
    @Override public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
        var panel = new DatabasesPanel(project);
        var content = ContentFactory.getInstance().createContent(panel, "", false);
        content.setDisposer(panel);
        toolWindow.getContentManager().addContent(content);
    }
}
