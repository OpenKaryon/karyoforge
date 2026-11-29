package org.openkaryon.karyoforge.usage;

import org.jdom.Element;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.ConcurrentModificationException;
import java.util.stream.Collectors;
import org.openkaryon.karyoforge.usage.UsageSnapshot.Onboarding;

/** Owns only usage preferences; SDKs, runs, credentials and provider state stay in their existing stores. */
final class UsageStateStore {
    static final int VERSION = 1;

    private Element state = new Element("usage").setAttribute("version", Integer.toString(VERSION));
    private long revision;

    synchronized Element save() { return state.clone(); }
    synchronized void load(Element incoming) { state = incoming.clone(); revision++; }

    synchronized UsageSnapshot snapshot() {
        int version;
        try { version = Integer.parseInt(state.getAttributeValue("version", "0")); }
        catch (NumberFormatException invalid) { version = -1; }
        boolean readable = version >= 0 && version <= VERSION;
        if (!readable) return new UsageSnapshot(revision, version, false, false,
                UsageSelection.GENERAL, Onboarding.PENDING, false);
        Onboarding onboarding;
        try { onboarding = Onboarding.valueOf(state.getAttributeValue("onboarding", "PENDING")); }
        catch (IllegalArgumentException unknown) { onboarding = Onboarding.DISMISSED; }
        var overrides = new LinkedHashMap<String, Boolean>();
        Element section = state.getChild("overrides");
        if (section != null) for (var entry : section.getChildren("entry")) {
            String id = entry.getAttributeValue("id"), value = entry.getAttributeValue("value");
            if (id != null && ("true".equals(value) || "false".equals(value))) overrides.put(id, Boolean.valueOf(value));
        }
        return new UsageSnapshot(revision, version, true, "true".equals(state.getAttributeValue("projectOverride")),
                new UsageSelection(readIds("roles"), readIds("modules"), readIds("languages"), overrides),
                onboarding, "true".equals(state.getAttributeValue("migrationReviewed")));
    }

    synchronized void apply(long expectedRevision, UsageSelection selection, boolean projectOverride,
                            Onboarding onboarding, boolean migrationReviewed) {
        requireEditable(expectedRevision);
        // Build and validate the complete replacement before publishing any of it.
        Element replacement = state.clone();
        syncIds(replacement, "roles", selection.roles(), UsageCatalog.Role.values());
        syncIds(replacement, "modules", selection.modules(), UsageCatalog.Module.values());
        syncIds(replacement, "languages", selection.languages(), UsageCatalog.Focus.values());
        Element overrides = child(replacement, "overrides");
        Set<String> known = ids(UsageCatalog.Capability.values());
        for (var entry : java.util.List.copyOf(overrides.getChildren("entry"))) {
            String id = entry.getAttributeValue("id");
            if (id != null && known.contains(id) && !selection.overrides().containsKey(id)) entry.detach();
        }
        selection.overrides().forEach((id, value) -> {
            var matching = overrides.getChildren("entry").stream()
                    .filter(e -> id.equals(e.getAttributeValue("id"))).toList();
            if (matching.isEmpty()) overrides.addContent(new Element("entry").setAttribute("id", id).setAttribute("value", value.toString()));
            else for (var entry : matching) entry.setAttribute("value", value.toString());
        });
        replacement.setAttribute("version", Integer.toString(VERSION));
        replacement.setAttribute("projectOverride", Boolean.toString(projectOverride));
        replacement.setAttribute("onboarding", java.util.Objects.requireNonNull(onboarding).name());
        replacement.setAttribute("migrationReviewed", Boolean.toString(migrationReviewed));
        state = replacement; revision++;
    }

    synchronized void dismissOnboarding(long expectedRevision) {
        requireEditable(expectedRevision);
        if (snapshot().onboarding() != Onboarding.PENDING) return;
        Element replacement = state.clone();
        replacement.setAttribute("onboarding", Onboarding.DISMISSED.name());
        replacement.setAttribute("version", Integer.toString(VERSION));
        state = replacement; revision++;
    }

    synchronized void clearProjectOverride(long expectedRevision) {
        requireEditable(expectedRevision);
        Element replacement = state.clone();
        replacement.setAttribute("projectOverride", "false");
        replacement.setAttribute("version", Integer.toString(VERSION));
        state = replacement; revision++;
    }

    private void requireEditable(long expectedRevision) {
        if (!snapshot().readable()) throw new IllegalStateException("Usage preferences were written by an unsupported schema version; retain them unchanged.");
        if (revision != expectedRevision) throw new ConcurrentModificationException("Usage preferences changed while this draft was open; review the current choices.");
    }

    private Set<String> readIds(String sectionName) {
        Element section = state.getChild(sectionName);
        var result = new LinkedHashSet<String>();
        if (section != null) for (var entry : section.getChildren("id")) {
            String id = entry.getAttributeValue("value");
            if (id != null && !id.isBlank()) result.add(id);
        }
        return result;
    }

    private static Element child(Element root, String name) {
        Element child = root.getChild(name);
        if (child == null) { child = new Element(name); root.addContent(child); }
        return child;
    }

    private static Set<String> ids(UsageCatalog.Entry[] entries) {
        return Arrays.stream(entries).map(UsageCatalog.Entry::id).collect(Collectors.toUnmodifiableSet());
    }

    private static void syncIds(Element root, String name, Set<String> selected, UsageCatalog.Entry[] catalog) {
        Element section = child(root, name);
        Set<String> known = ids(catalog);
        for (var entry : java.util.List.copyOf(section.getChildren("id"))) {
            String id = entry.getAttributeValue("value");
            if (id != null && known.contains(id) && !selected.contains(id)) entry.detach();
        }
        for (String id : selected.stream().sorted().toList()) {
            if (section.getChildren("id").stream().noneMatch(e -> id.equals(e.getAttributeValue("value"))))
                section.addContent(new Element("id").setAttribute("value", id));
        }
    }
}
