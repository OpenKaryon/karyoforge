package org.openkaryon.karyoforge.usage;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Immutable local choices. Unknown IDs survive persistence but grant no capability. */
public record UsageSelection(Set<String> roles, Set<String> modules, Set<String> languages,
                             Map<String, Boolean> overrides) {
    public static final UsageSelection GENERAL = new UsageSelection(Set.of(), Set.of(), Set.of(), Map.of());

    public UsageSelection {
        roles = roles.isEmpty() ? Set.of(UsageCatalog.Role.EVERYDAY.id()) : Set.copyOf(roles);
        modules = Set.copyOf(modules);
        languages = Set.copyOf(languages);
        overrides = Map.copyOf(overrides);
    }

    public static UsageSelection of(Set<UsageCatalog.Role> roles, Set<UsageCatalog.Module> modules,
                                    Set<UsageCatalog.Focus> languages,
                                    Map<UsageCatalog.Capability, Boolean> overrides) {
        return new UsageSelection(ids(roles), ids(modules), ids(languages), overrides.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(e -> e.getKey().id(), Map.Entry::getValue)));
    }

    private static Set<String> ids(Set<? extends UsageCatalog.Entry> entries) {
        return entries.stream().map(UsageCatalog.Entry::id).collect(Collectors.toUnmodifiableSet());
    }
}
