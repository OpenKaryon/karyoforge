package org.openkaryon.karyoforge.usage;

import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/** Application settings pass no project, so their choices never follow editor focus. */
public final class UsageCapabilities {
    private UsageCapabilities() {}

    public static CapabilityResolver.Request request(@Nullable Project project,
            Set<UsageCatalog.Capability> explicitContext, Set<UsageCatalog.Capability> activeOperations,
            Set<UsageCatalog.Capability> unavailableProviders) {
        UsageSelection application = ApplicationUsagePreferences.getInstance().snapshot().selection();
        UsageSelection override = null;
        if (project != null && !project.isDisposed()) {
            var local = ProjectUsagePreferences.getInstance(project).snapshot();
            if (local.readable() && local.projectOverride()) override = local.selection();
        }
        return new CapabilityResolver.Request(application, override, explicitContext, activeOperations, unavailableProviders);
    }
}
