package org.openkaryon.karyoforge.usage;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.Nullable;
import com.intellij.openapi.util.Disposer;
import java.util.concurrent.atomic.AtomicBoolean;

/** Welcome and project fallback share the same app-wide transaction and one-dialog guard. */
public final class UsageOnboarding {
    private static final AtomicBoolean OPEN = new AtomicBoolean();
    private UsageOnboarding() {}
    static boolean pending() {
        var current = ApplicationUsagePreferences.getInstance().snapshot();
        return current.readable() && current.onboarding() == UsageSnapshot.Onboarding.PENDING;
    }
    static boolean automaticAllowed(@Nullable Project project) {
        var app = ApplicationManager.getApplication();
        return !app.isUnitTestMode() && !app.isHeadlessEnvironment()
                && (project == null || !project.isDefault() && !project.isDisposed()) && pending();
    }
    static void offer(@Nullable Project project) {
        if (!automaticAllowed(project)) return;
        ApplicationManager.getApplication().invokeLater(() -> {
            if (automaticAllowed(project)) open(project, false);
        }, ModalityState.nonModal());
    }
    public static void open(@Nullable Project project, boolean projectOnly) {
        if (project != null && project.isDisposed() || !OPEN.compareAndSet(false, true)) return;
        try {
            var wizard = new UsageWizard(project, projectOnly);
            Disposer.register(wizard.getDisposable(), () -> OPEN.set(false));
            wizard.show();
        } catch (RuntimeException | Error failure) { OPEN.set(false); throw failure; }
    }
}
