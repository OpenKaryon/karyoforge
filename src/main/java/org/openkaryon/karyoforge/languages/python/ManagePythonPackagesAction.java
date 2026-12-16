package org.openkaryon.karyoforge.languages.python;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.ui.Messages;
import com.jetbrains.python.sdk.PythonSdkUtil;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.List;

public final class ManagePythonPackagesAction extends DumbAwareAction {
    private static final String TITLE = "Manage Python Packages";

    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }

    @Override public void update(@NotNull AnActionEvent event) {
        event.getPresentation().setEnabledAndVisible(PythonModuleContext.visible(event));
    }

    @Override public void actionPerformed(@NotNull AnActionEvent event) {
        if (!PythonModuleContext.visible(event)) return;
        var module = PythonModuleContext.choose(event);
        if (module == null) return;
        try {
            load(module, PythonDependencyOperations.selected(module), null);
        } catch (IllegalArgumentException error) {
            Messages.showErrorDialog(module.getProject(), error.getMessage(), TITLE);
        }
    }

    static boolean current(Module module, PythonDependencyOperations.Environment environment) {
        return ReadAction.compute(() -> {
            if (module.isDisposed() || PythonSdkUtil.findPythonSdk(module) != environment.sdk()) return false;
            String home = environment.sdk().getHomePath();
            return home != null && Path.of(home).toAbsolutePath().normalize().equals(environment.python());
        });
    }

    private static void load(Module module, PythonDependencyOperations.Environment environment,
                             PackageDialog.Change change) {
        var project = module.getProject();
        new Task.Backgroundable(project, TITLE, true) {
            private List<PackageDialog.Entry> entries;

            @Override public void run(@NotNull ProgressIndicator indicator) {
                if (!current(module, environment)) throw new IllegalStateException("Interpreter changed. Reopen Packages.");
                try {
                    if (change != null) {
                        PythonDependencyOperations.run(project, module, environment, environment.python().getParent(),
                                change.arguments(), TITLE, indicator);
                    }
                    indicator.checkCanceled();
                    var packages = change == null ? environment.packages().refreshAndGetPackages(true)
                            : environment.packages().getPackages();
                    if (packages == null) throw new IllegalStateException("No package data. Refresh Python Packages.");
                    entries = packages.stream().map(p -> new PackageDialog.Entry(p.getName(), p.getVersion()))
                            .sorted(java.util.Comparator.comparing(PackageDialog.Entry::name, String.CASE_INSENSITIVE_ORDER))
                            .toList();
                } catch (com.intellij.execution.ExecutionException error) {
                    throw new IllegalStateException(error.getMessage(), error);
                }
            }

            @Override public void onSuccess() {
                if (!current(module, environment)) return;
                var dialog = new PackageDialog(project, module.getName(), environment.python(), entries);
                if (!dialog.showAndGet() || module.isDisposed()) return;
                var next = dialog.change();
                String action = next.install() ? "Install" : "Uninstall";
                if (Messages.showYesNoDialog(project, action + " " + next.name() + "?\nInterpreter: "
                        + environment.python() + "\nPip may run build code and change dependencies. "
                        + "Errors or cancellation can leave partial changes.", TITLE, action, "Cancel",
                        Messages.getWarningIcon()) == Messages.YES) load(module, environment, next);
            }

            @Override public void onThrowable(@NotNull Throwable failure) {
                if (!project.isDisposed()) Messages.showErrorDialog(project, failure.getMessage()
                        + "\nInterpreter: " + environment.python(), TITLE);
            }

            @Override public void onCancel() {
                if (change != null && !project.isDisposed()) Messages.showInfoMessage(project,
                        "Check Run output and installed packages before retrying.", TITLE);
            }
        }.queue();
    }
}
