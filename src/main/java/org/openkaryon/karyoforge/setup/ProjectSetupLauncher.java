package org.openkaryon.karyoforge.setup;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.notification.*;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import org.jetbrains.annotations.NotNull;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;

public final class ProjectSetupLauncher {
    public static final String DISMISSED = "org.openkaryon.karyoforge.projectSetup.dismissed";
    public static final String GROUP = "KaryoForge Project Setup";
    private static final Key<UUID> REQUEST = Key.create("org.openkaryon.karyoforge.projectSetup.request");
    private ProjectSetupLauncher() {}
    public static void open(Project project) { inspect(project, true); }
    static void offer(Project project) { inspect(project, false); }
    private static void inspect(Project project, boolean explicit) {
        if (project.isDisposed() || project.getBasePath() == null) return;
        UUID request = UUID.randomUUID(); project.putUserData(REQUEST, request);
        new Task.Backgroundable(project, "Inspect project setup", true) {
            private ProjectAssessment.Result result;
            private void check(ProgressIndicator indicator) {
                indicator.checkCanceled(); if (project.isDisposed() || !request.equals(project.getUserData(REQUEST))) throw new ProcessCanceledException();
            }
            @Override public void run(@NotNull ProgressIndicator indicator) {
                try { result = ProjectAssessment.read(project, Path.of(project.getBasePath()), SetupTools.system(), explicit,
                        kind -> explicit || org.openkaryon.karyoforge.usage.UsageRecommendations.recommends(project, kind), () -> check(indicator)); }
                catch (IOException failure) { throw new IllegalStateException("The project could not be inspected: " + failure.getMessage(), failure); }
            }
            @Override public void onSuccess() {
                if (project.isDisposed() || !request.equals(project.getUserData(REQUEST)) || result == null) return;
                if (!explicit) result = new ProjectAssessment.Result(result.items().stream()
                        .filter(item -> org.openkaryon.karyoforge.usage.UsageRecommendations.recommends(project, item.kind())).toList(), result.scan());
                if (explicit) {
                    var dialog = new ProjectSetupDialog(project, result);
                    if (dialog.showAndGet() && !dialog.applied().isEmpty()) report(project, "Set up: " + String.join("; ", dialog.applied()), NotificationType.INFORMATION);
                } else if (ProjectSetupStartup.allowed(project) && result.worthOffering()) {
                    var notification = group().createNotification("Set up this project?",
                            "KaryoForge found existing tools or modules that can be configured. Review the choices before applying.", NotificationType.INFORMATION);
                    notification.addAction(NotificationAction.createSimpleExpiring("Set Up Project...", () -> open(project)));
                    notification.addAction(NotificationAction.createSimpleExpiring("Don't Ask for This Project", () -> PropertiesComponent.getInstance(project).setValue(DISMISSED, true)));
                    notification.notify(project);
                }
            }
            @Override public void onThrowable(@NotNull Throwable failure) {
                if (explicit && !project.isDisposed() && request.equals(project.getUserData(REQUEST))) report(project, failure.getMessage(), NotificationType.WARNING);
            }
        }.queue();
    }
    private static NotificationGroup group() { return NotificationGroupManager.getInstance().getNotificationGroup(GROUP); }
    private static void report(Project project, String text, NotificationType type) { group().createNotification("KaryoForge project setup", text, type).notify(project); }
}
