package org.openkaryon.karyoforge.usage;

import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.Nullable;
import java.util.ConcurrentModificationException;

/** One preference transaction; reading or navigating it performs no runtime setup. */
final class UsageDraft {
    enum Scope { APPLICATION, PROJECT }
    final Scope scope;
    final Project project;
    final UsageSnapshot baseline;
    final UsageSnapshot application;
    final UsageSelection initial;

    UsageDraft(@Nullable Project project, Scope scope) {
        if (scope == Scope.PROJECT && project == null) throw new IllegalArgumentException("Project preferences require an open project.");
        this.project = project; this.scope = scope;
        application = ApplicationUsagePreferences.getInstance().snapshot();
        baseline = scope == Scope.APPLICATION ? application : ProjectUsagePreferences.getInstance(project).snapshot();
        initial = scope == Scope.PROJECT && !baseline.projectOverride() ? application.selection() : baseline.selection();
    }

    void apply(UsageSelection selected, boolean inherit) {
        if (scope == Scope.APPLICATION) ApplicationUsagePreferences.getInstance().finish(baseline.revision(), selected);
        else {
            if (project.isDisposed()) throw new IllegalStateException("The project was closed; no preferences were applied.");
            var target = ProjectUsagePreferences.getInstance(project);
            if (inherit) target.useApplicationDefaults(baseline.revision());
            else {
                if (!baseline.projectOverride() && ApplicationUsagePreferences.getInstance().snapshot().revision() != application.revision())
                    throw new ConcurrentModificationException("Application defaults changed while this project draft was open; reset and review the current choices.");
                target.applyOverride(baseline.revision(), selected);
            }
        }
    }

    void cancel() {
        if (scope != Scope.APPLICATION || baseline.onboarding() != UsageSnapshot.Onboarding.PENDING) return;
        var target = ApplicationUsagePreferences.getInstance(); var current = target.snapshot();
        if (current.readable() && current.onboarding() == UsageSnapshot.Onboarding.PENDING) {
            try { target.dismissOnboarding(current.revision()); }
            catch (ConcurrentModificationException newer) { /* Preserve a competing edit rather than adopting this discarded draft. */ }
        }
    }
}
