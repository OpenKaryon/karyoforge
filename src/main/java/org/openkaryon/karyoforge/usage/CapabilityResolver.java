package org.openkaryon.karyoforge.usage;

import java.util.Objects;
import java.util.Set;

import static org.openkaryon.karyoforge.usage.UsageCatalog.*;

/** Pure decisions: inputs describe explicit context, not inferred professions or running services. */
public final class CapabilityResolver {
    private CapabilityResolver() {}

    public enum Origin { COMMON, ACTIVE_OPERATION, CONTEXT, MANUAL_ON, MANUAL_OFF, MODULE, LANGUAGE, ROLE, UNSELECTED }
    public record Decision(boolean visible, boolean providerAvailable, Origin origin) {}

    public record Request(UsageSelection application, UsageSelection projectOverride,
                          Set<Capability> explicitContext, Set<Capability> activeOperations,
                          Set<Capability> unavailableProviders) {
        public Request {
            Objects.requireNonNull(application);
            explicitContext = Set.copyOf(explicitContext);
            activeOperations = Set.copyOf(activeOperations);
            unavailableProviders = Set.copyOf(unavailableProviders);
        }
        public UsageSelection effectiveSelection() { return projectOverride == null ? application : projectOverride; }
    }

    public static Decision resolve(Request request, Capability capability) {
        Objects.requireNonNull(capability);
        Origin origin = origin(request, capability);
        boolean visible = origin != Origin.MANUAL_OFF && origin != Origin.UNSELECTED;
        return new Decision(visible, !request.unavailableProviders().contains(capability), origin);
    }

    private static Origin origin(Request request, Capability capability) {
        if (COMMON.contains(capability)) return Origin.COMMON;
        if (request.activeOperations().contains(capability)) return Origin.ACTIVE_OPERATION;
        if (request.explicitContext().contains(capability)) return Origin.CONTEXT;
        UsageSelection selected = request.effectiveSelection();
        Boolean manual = selected.overrides().get(capability.id());
        if (manual != null) return manual ? Origin.MANUAL_ON : Origin.MANUAL_OFF;
        for (var module : UsageCatalog.Module.values())
            if (selected.modules().contains(module.id()) && module.capabilities().contains(capability)) return Origin.MODULE;
        for (var focus : Focus.values())
            if (selected.languages().contains(focus.id()) && focus.capability() == capability) return Origin.LANGUAGE;
        for (var role : Role.values())
            if (selected.roles().contains(role.id()) && role.recommendations().contains(capability)) return Origin.ROLE;
        return Origin.UNSELECTED;
    }
}
