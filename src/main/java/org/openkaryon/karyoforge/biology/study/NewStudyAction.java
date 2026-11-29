package org.openkaryon.karyoforge.biology.study;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.LocalFileSystem;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/** Native entry point; creation never imports a project or starts a runtime. */
public final class NewStudyAction extends DumbAwareAction {
    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }
    @Override public void update(@NotNull AnActionEvent event) {
        var project = event.getProject();
        event.getPresentation().setEnabledAndVisible(project != null && !project.isDisposed() && org.openkaryon.karyoforge.usage.UsageActions.allowed(event, org.openkaryon.karyoforge.usage.UsageCatalog.Capability.STUDIES));
    }
    @Override public void actionPerformed(@NotNull AnActionEvent event) {
        var project = event.getProject();
        if (project == null || project.isDisposed() || !org.openkaryon.karyoforge.usage.UsageActions.allowed(event, org.openkaryon.karyoforge.usage.UsageCatalog.Capability.STUDIES)) return;
        var dialog = new StudyDialog(project);
        if (dialog.showAndGet()) start(project, dialog.choice());
    }

    static CompletableFuture<Path> start(Project project, StudyDialog.Choice choice) {
        var completion = new CompletableFuture<Path>();
        new Task.Backgroundable(project, "Create study scaffold", true) {
            private Path created;
            private String cancellation = "Creation cancelled before making a study folder.";

            @Override public void run(@NotNull ProgressIndicator indicator) {
                try {
                    created = StudyScaffold.create(choice.parent(), choice.name(), choice.template(),
                            () -> indicator.isCanceled() || project.isDisposed());
                } catch (StudyScaffold.Cancelled stopped) {
                    cancellation = stopped.getMessage();
                    throw new ProcessCanceledException();
                } catch (java.io.IOException failure) {
                    throw new IllegalStateException(failure.getMessage(), failure);
                }
            }
            @Override public void onSuccess() {
                if (project.isDisposed() || created == null) {
                    completion.completeExceptionally(new ProcessCanceledException());
                    return;
                }
                var readme = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(created.resolve("README.md"));
                if (readme != null) FileEditorManager.getInstance(project).openFile(readme, true);
                completion.complete(created);
            }
            @Override public void onThrowable(@NotNull Throwable failure) {
                completion.completeExceptionally(failure);
                if (!project.isDisposed()) Messages.showErrorDialog(project, failure.getMessage(), "Create Study");
            }
            @Override public void onCancel() {
                completion.completeExceptionally(new ProcessCanceledException());
                if (!project.isDisposed()) Messages.showInfoMessage(project,
                        created == null ? cancellation : "Creation cancelled. Files already created remain in " + created + ".", "Create Study");
            }
        }.queue();
        return completion;
    }
}
