package org.openkaryon.karyoforge.usage;

import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.FileEditorManagerEvent;
import com.intellij.openapi.fileEditor.FileEditorManagerListener;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.openapi.wm.ex.ToolWindowManagerListener;
import org.jetbrains.annotations.NotNull;
import java.util.List;

public final class UsageWindowListener implements ToolWindowManagerListener, FileEditorManagerListener {
    private final Project project;
    public UsageWindowListener(Project project) { this.project = project; }
    private void refresh() { if (!project.isDisposed()) UsageUi.getInstance(project).requestRefresh(); }
    @Override public void toolWindowsRegistered(@NotNull List<String> ids, @NotNull ToolWindowManager manager) { refresh(); }
    @Override public void stateChanged(@NotNull ToolWindowManager manager) { refresh(); }
    @Override public void fileOpened(@NotNull FileEditorManager manager, @NotNull VirtualFile file) { refresh(); }
    @Override public void fileClosed(@NotNull FileEditorManager manager, @NotNull VirtualFile file) { refresh(); }
    @Override public void selectionChanged(@NotNull FileEditorManagerEvent event) { refresh(); }
}
