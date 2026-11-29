package org.openkaryon.karyoforge.usage;

import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;
import static org.openkaryon.karyoforge.usage.UsageCatalog.*;

public final class CapabilityResolverTest {
    private CapabilityResolver.Request request(UsageSelection selected) {
        return new CapabilityResolver.Request(selected, null, Set.of(), Set.of(), Set.of());
    }
    private boolean visible(UsageSelection selected, Capability capability) {
        return CapabilityResolver.resolve(request(selected), capability).visible();
    }

    @Test public void everyRoleCombinationRetainsCommonFilesWithoutSelectingLanguagesOrModules() {
        for (int mask = 0; mask < 16; mask++) {
            var roles = EnumSet.noneOf(Role.class);
            for (int bit = 0; bit < 4; bit++) if ((mask & (1 << bit)) != 0) roles.add(Role.values()[bit]);
            var selected = UsageSelection.of(roles, Set.of(), Set.of(), Map.of());
            for (var common : COMMON) assertTrue("mask=" + mask, visible(selected, common));
            assertTrue(selected.modules().isEmpty()); assertTrue(selected.languages().isEmpty());
            assertEquals((mask & 2) != 0, visible(selected, Capability.BUILD_WORKFLOWS));
            assertEquals((mask & 12) != 0, visible(selected, Capability.NOTEBOOK_WORKFLOWS));
            for (var unrelated : Set.of(Capability.STUDIES, Capability.DATABASES, Capability.REMOTE_HPC,
                    Capability.CONTAINERS, Capability.R_SETUP, Capability.PYTHON_SETUP, Capability.NEXTFLOW_SETUP,
                    Capability.SNAKEMAKE_SETUP, Capability.LANGUAGE_SERVERS, Capability.PIPELINE_GRAPH))
                assertFalse(unrelated + " mask=" + mask, visible(selected, unrelated));
        }
    }

    @Test public void optionalModulesAreIndependentForAllSixteenCombinations() {
        for (int mask = 0; mask < 16; mask++) {
            var modules = EnumSet.noneOf(UsageCatalog.Module.class);
            for (int bit = 0; bit < 4; bit++) if ((mask & (1 << bit)) != 0) modules.add(UsageCatalog.Module.values()[bit]);
            var selected = UsageSelection.of(Set.of(), modules, Set.of(), Map.of());
            assertEquals((mask & 1) != 0, visible(selected, Capability.STUDIES));
            assertEquals((mask & 2) != 0, visible(selected, Capability.DATABASES));
            assertEquals((mask & 4) != 0, visible(selected, Capability.REMOTE_HPC));
            assertEquals((mask & 8) != 0, visible(selected, Capability.CONTAINERS));
            assertFalse(visible(selected, Capability.R_SETUP)); assertFalse(visible(selected, Capability.PYTHON_SETUP));
        }
    }

    @Test public void manualChoicesWinOverCombinedRolesAndModulesButNeverCommonOrActiveWork() {
        var selected = UsageSelection.of(EnumSet.allOf(Role.class), EnumSet.allOf(UsageCatalog.Module.class),
                EnumSet.allOf(Focus.class), Map.of(Capability.STUDIES, false, Capability.BUILD_WORKFLOWS, false,
                        Capability.DATABASES, false, Capability.REMOTE_HPC, false, Capability.COMMON_FILES, false,
                        Capability.FILE_EXECUTION, false, Capability.PIPELINE_GRAPH, true));
        assertFalse(visible(selected, Capability.STUDIES)); assertFalse(visible(selected, Capability.BUILD_WORKFLOWS));
        assertTrue(visible(selected, Capability.COMMON_FILES)); assertTrue(visible(selected, Capability.FILE_EXECUTION));
        assertEquals(CapabilityResolver.Origin.MANUAL_ON, CapabilityResolver.resolve(request(selected), Capability.PIPELINE_GRAPH).origin());
        var active = new CapabilityResolver.Request(selected, null, Set.of(Capability.DATABASES), Set.of(Capability.REMOTE_HPC), Set.of());
        assertEquals(CapabilityResolver.Origin.CONTEXT, CapabilityResolver.resolve(active, Capability.DATABASES).origin());
        assertEquals(CapabilityResolver.Origin.ACTIVE_OPERATION, CapabilityResolver.resolve(active, Capability.REMOTE_HPC).origin());
        assertEquals(Boolean.FALSE, selected.overrides().get(Capability.REMOTE_HPC.id()));
    }

    @Test public void missingProvidersDoNotBecomeInstalledBySelectingAWorkflow() {
        var selected = UsageSelection.of(Set.of(Role.SCIENCE_DATA), Set.of(), Set.of(Focus.R), Map.of());
        var missing = new CapabilityResolver.Request(selected, null, Set.of(), Set.of(), Set.of(Capability.R_SETUP));
        var decision = CapabilityResolver.resolve(missing, Capability.R_SETUP);
        assertTrue(decision.visible()); assertFalse(decision.providerAvailable());
        assertEquals(CapabilityResolver.Origin.LANGUAGE, decision.origin());
        assertFalse(visible(selected, Capability.NEXTFLOW_SETUP));
    }

    @Test public void projectOverridesReplaceOnlyThatProjectsDefaults() {
        var app = UsageSelection.of(Set.of(Role.DEVELOPMENT), Set.of(UsageCatalog.Module.DATABASES), Set.of(Focus.JVM), Map.of());
        var project = UsageSelection.of(Set.of(Role.SCIENCE_DATA), Set.of(UsageCatalog.Module.REMOTE_HPC), Set.of(Focus.R), Map.of());
        var first = new CapabilityResolver.Request(app, project, Set.of(), Set.of(), Set.of());
        var second = new CapabilityResolver.Request(app, UsageSelection.GENERAL, Set.of(), Set.of(), Set.of());
        assertTrue(CapabilityResolver.resolve(first, Capability.R_SETUP).visible());
        assertFalse(CapabilityResolver.resolve(first, Capability.DATABASES).visible());
        assertFalse(CapabilityResolver.resolve(second, Capability.R_SETUP).visible());
        assertTrue(visible(app, Capability.DATABASES)); assertFalse(visible(app, Capability.R_SETUP));
    }

    @Test public void unknownIdsAndExcludedAgentModuleGrantNothing() {
        var selected = new UsageSelection(Set.of("future-role"), Set.of("console-agents", "future-module"),
                Set.of("future-language"), Map.of("future-capability", true));
        for (var capability : Capability.values()) assertEquals(COMMON.contains(capability), visible(selected, capability));
        assertFalse(Arrays.stream(UsageCatalog.Module.values()).anyMatch(m -> m.id().contains("agent")));
    }

    @Test public void draftsAndContextAreImmutableAndRetainNoMutableCallerCollections() {
        var roles = new HashSet<>(Set.of("development")); var overrides = new HashMap<>(Map.of("databases", false));
        var selection = new UsageSelection(roles, Set.of(), Set.of(), overrides); roles.clear(); overrides.clear();
        assertTrue(selection.roles().contains("development")); assertEquals(Boolean.FALSE, selection.overrides().get("databases"));
        var context = EnumSet.of(Capability.DATABASES);
        var request = new CapabilityResolver.Request(selection, null, context, Set.of(), Set.of()); context.clear();
        assertTrue(CapabilityResolver.resolve(request, Capability.DATABASES).visible());
        assertThrows(UnsupportedOperationException.class, () -> selection.roles().clear());
        assertThrows(UnsupportedOperationException.class, () -> request.explicitContext().clear());
    }

    @Test public void everyLanguageFocusIsExplicitAndHasItsOwnProviderBoundary() {
        for (var focus : Focus.values()) {
            var selected = UsageSelection.of(Set.of(), Set.of(), Set.of(focus), Map.of());
            assertTrue(focus.id(), visible(selected, focus.capability()));
            assertFalse(focus.providerHint().isBlank());
            assertEquals(Set.of(focus.id()), selected.languages());
        }
        assertTrue(Focus.WEB.providerHint().contains("not bundled"));
        assertEquals(Set.of("everyday", "development", "science-data", "ml-ai"),
                Arrays.stream(Role.values()).map(Role::id).collect(java.util.stream.Collectors.toSet()));
    }
}
