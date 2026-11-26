package org.openkaryon.karyoforge.actions;

import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.ui.popup.ListPopup;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class WorkflowPaletteAction extends DumbAwareAction {
    static final String TOOLS_GROUP_ID = "org.openkaryon.karyoforge.tools";

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(@NotNull AnActionEvent event) {
        var project = event.getProject();
        event.getPresentation().setEnabledAndVisible(project != null && !project.isDisposed());
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent event) {
        var popup = createPopup(event);
        if (popup != null) {
            popup.showInBestPositionFor(event.getDataContext());
        }
    }

    static @Nullable ListPopup createPopup(AnActionEvent event) {
        var project = event.getProject();
        if (project == null || project.isDisposed()) return null;
        if (!(ActionManager.getInstance().getAction(TOOLS_GROUP_ID) instanceof ActionGroup tools)) return null;
        return JBPopupFactory.getInstance().createActionGroupPopup(
                "KaryoForge Workflows", tools, event.getDataContext(),
                JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, false);
    }
}
