package org.openkaryon.karyoforge.usage;

import com.intellij.openapi.project.Project;
import org.openkaryon.karyoforge.setup.ProjectKind;
import java.util.Set;

/** Detected names provide evidence, never a role/module assignment. Only passive recommendations are filtered. */
public final class UsageRecommendations {
    private UsageRecommendations() {}
    public static boolean projectOffersEnabled(Project project) {
        return !UsageOnboarding.pending() && java.util.Arrays.stream(ProjectKind.values()).anyMatch(kind -> recommends(project, kind));
    }
    public static boolean recommends(Project project, ProjectKind kind) {
        var request = UsageCapabilities.request(project, Set.of(), Set.of(), Set.of()); var selected = request.effectiveSelection();
        if (kind == ProjectKind.JUPYTER) return CapabilityResolver.resolve(request, UsageCatalog.Capability.NOTEBOOK_WORKFLOWS).visible();
        String focusId = kind.pack() != null ? kind.pack().key() : kind.name().toLowerCase(java.util.Locale.ROOT);
        var focus = java.util.Arrays.stream(UsageCatalog.Focus.values()).filter(f -> f.id().equals(focusId)).findFirst().orElse(null);
        if (focus == null) return false;
        boolean chosen = selected.languages().contains(focusId);
        boolean biological = selected.modules().contains(UsageCatalog.Module.BIOINFORMATICS.id())
                && Set.of("nextflow", "snakemake", "wdl", "cwl").contains(focusId);
        return (chosen || biological) && CapabilityResolver.resolve(request, focus.capability()).visible();
    }
}
