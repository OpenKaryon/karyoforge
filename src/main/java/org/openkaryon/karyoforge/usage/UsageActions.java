package org.openkaryon.karyoforge.usage;

import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.fileEditor.FileEditorManager;
import org.openkaryon.karyoforge.usage.UsageCatalog.Capability;

/** The same event policy is used by update and invocation, including palette and shortcut paths. */
public final class UsageActions {
    private UsageActions() {}
    public static boolean allowed(AnActionEvent event, Capability capability) {
        var project = event.getProject(); if (project == null || project.isDisposed()) return false;
        var file = event.getData(CommonDataKeys.VIRTUAL_FILE);
        if (file == null) {
            var selected = FileEditorManager.getInstance(project).getSelectedFiles();
            if (selected.length > 0) file = selected[0];
        }
        return UsageUi.visible(project, capability, file);
    }
}
