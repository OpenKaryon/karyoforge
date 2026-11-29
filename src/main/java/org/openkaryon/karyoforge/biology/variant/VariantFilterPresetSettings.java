package org.openkaryon.karyoforge.biology.variant;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.RoamingType;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import org.jetbrains.annotations.NotNull;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** Native application settings retain an ordered, defensively copied preset catalog. */
@Service(Service.Level.APP)
@State(name = "org.openkaryon.karyoforge.variant.filters", storages = @Storage(value = "karyoforge-variant-filters.xml", roamingType = RoamingType.DISABLED))
public final class VariantFilterPresetSettings implements PersistentStateComponent<VariantFilterPresetSettings.Snapshot> {
    private List<VariantFilterPresets.Preset> presets = VariantFilterPresets.defaults();
    private List<String> warnings = List.of();
    public static VariantFilterPresetSettings getInstance() {return ApplicationManager.getApplication().getService(VariantFilterPresetSettings.class);}
    public synchronized List<VariantFilterPresets.Preset> presets() {return presets;}
    public synchronized List<String> loadWarnings() {return warnings;}
    public synchronized VariantFilterPresets.Preset save(String name, String expression) throws VariantFilter.SyntaxError {
        VariantFilter.parse(expression);if (expression == null || expression.isBlank()) throw new IllegalArgumentException("Choose filters or enter a condition before saving a preset.");
        String trimmed = new VariantFilterPresets.Preset("name-validation", name, List.of(expression)).name();String id = presets.stream().filter(preset -> preset.name().equals(trimmed)).map(VariantFilterPresets.Preset::id).findFirst().orElseGet(() -> "custom-" + UUID.randomUUID());
        var saved = new VariantFilterPresets.Preset(id, trimmed, List.of(expression));var next = new ArrayList<VariantFilterPresets.Preset>();for (var preset : presets) if (!preset.name().equals(trimmed)) next.add(preset);next.add(saved);presets = VariantFilterPresets.catalog(next);warnings = List.of();return saved;
    }
    public synchronized boolean remove(String id) {
        var next = presets.stream().filter(preset -> !preset.id().equals(id)).toList();if (next.size() == presets.size()) return false;presets = next;warnings = List.of();return true;
    }
    /** A stale settings draft cannot overwrite filters saved by another native editor. */
    public synchronized boolean replace(List<VariantFilterPresets.Preset> original, List<VariantFilterPresets.Preset> edited) {
        if (!presets.equals(original)) return false;presets = VariantFilterPresets.catalog(edited);warnings = List.of();return true;
    }
    public synchronized void resetDefaults() {presets = VariantFilterPresets.defaults();warnings = List.of();}
    @Override public synchronized @NotNull Snapshot getState() {var snapshot = new Snapshot();snapshot.presets = entries(presets);return snapshot;}
    @Override public synchronized void loadState(@NotNull Snapshot snapshot) {
        var issues = new ArrayList<String>();
        if (snapshot == null || snapshot.presets == null) {warnings = List.of("The saved variant preset list is missing; existing presets were retained.");return;}
        var valid = new ArrayList<VariantFilterPresets.Preset>();var ids = new HashSet<String>();var names = new HashSet<String>();int used = 0, inspected = 0, inspectedUnits = 0;
        int count = Math.min(snapshot.presets.size(), 512);if (count < snapshot.presets.size()) issue(issues, "Only the first 512 saved variant preset entries were inspected.");
        entries: for (int index = 0; index < count; index++) {
            if (valid.size() == VariantFilterPresets.MAX_PRESETS) {issue(issues, "Only the first 128 valid variant presets were retained.");break;}
            var entry = snapshot.presets.get(index);
            try {
                if (entry == null || entry.expressions == null) throw new IllegalArgumentException("Missing preset fields.");
                boolean encoded = "utf8-base64".equals(entry.encoding);if (entry.encoding != null && !entry.encoding.isEmpty() && !encoded) throw new IllegalArgumentException("Unsupported preset text encoding.");String name = decode(entry.name, encoded, VariantFilterPresets.MAX_NAME_BYTES);var expressions = new ArrayList<String>();
                int alternatives = Math.min(entry.expressions.size(), VariantFilterPresets.MAX_ALTERNATIVES);if (alternatives < entry.expressions.size()) issue(issues, "Extra alternatives of saved preset " + (index + 1) + " were omitted.");
                for (int alternative = 0; alternative < alternatives; alternative++) {
                    String raw = entry.expressions.get(alternative);int maximum = encoded ? encodedLength(VariantFilter.MAX_BYTES) : VariantFilter.MAX_BYTES;
                    if (raw == null || raw.length() > maximum) {issue(issues, "An oversized expression of saved preset " + (index + 1) + " was omitted.");continue;}
                    if (raw.length() > 2 * VariantFilterPresets.MAX_TOTAL_BYTES - inspectedUnits) {issue(issues, "The saved preset text inspection budget was reached; later entries were not loaded.");break entries;}inspectedUnits += raw.length();
                    String expression;
                    try {expression = decode(raw, encoded, VariantFilter.MAX_BYTES);}catch (IllegalArgumentException invalid) {issue(issues, "An invalid encoded expression of saved preset " + (index + 1) + " was omitted.");continue;}
                    if (VariantFilterPresets.persistable(expression, VariantFilter.MAX_BYTES)) {
                        int size = expression.getBytes(StandardCharsets.UTF_8).length;
                        if (size > 2 * VariantFilterPresets.MAX_TOTAL_BYTES - inspected) {issue(issues, "The saved preset text inspection budget was reached; later entries were not loaded.");break entries;}inspected += size;
                        expressions.add(expression);
                        try {VariantFilter.parse(expression);}catch (VariantFilter.SyntaxError invalid) {issue(issues, "Saved preset " + (index + 1) + " contains invalid syntax in alternative " + (alternative + 1) + "; it was retained for editing.");}
                    }else issue(issues, "An invalid expression of saved preset " + (index + 1) + " was omitted.");
                }
                String id = entry.id;if (id != null && id.length() > 80) throw new IllegalArgumentException("Invalid preset identity length.");
                if (id == null || id.isBlank()) {
                    if (name == null || !VariantFilterPresets.persistable(name, VariantFilterPresets.MAX_NAME_BYTES)) throw new IllegalArgumentException("Invalid preset name.");
                    id = "imported-" + UUID.nameUUIDFromBytes((name.strip() + '\0' + String.join("\0", expressions)).getBytes(StandardCharsets.UTF_8));
                }
                var preset = new VariantFilterPresets.Preset(id, name, expressions);int bytes = VariantFilterPresets.bytes(preset);
                if (ids.contains(preset.id()) || names.contains(preset.name())) throw new IllegalArgumentException("Duplicate preset identity or name.");
                if (bytes > VariantFilterPresets.MAX_TOTAL_BYTES - used) throw new IllegalArgumentException("Combined preset text limit exceeded.");
                ids.add(preset.id());names.add(preset.name());valid.add(preset);used += bytes;
            }catch (IllegalArgumentException invalid) {issue(issues, "Saved variant preset " + (index + 1) + " was ignored: " + invalid.getMessage());}
        }
        // An explicitly empty catalog stays empty; malformed nonempty input does not erase a usable catalog.
        if (!valid.isEmpty() || snapshot.presets.isEmpty()) presets = List.copyOf(valid);
        else issue(issues, "No valid saved presets were found; existing presets were retained.");warnings = List.copyOf(issues);
    }
    private static void issue(List<String> issues, String message) {if (issues.size() < 16) issues.add(message);}
    private static int encodedLength(int bytes) {return 4 * ((bytes + 2) / 3);}
    private static String decode(String value, boolean encoded, int maximum) {
        if (!encoded) return value;
        if (value == null || value.length() > encodedLength(maximum)) throw new IllegalArgumentException("Encoded preset text is oversized.");
        try {
            byte[] bytes = java.util.Base64.getDecoder().decode(value);if (bytes.length > maximum) throw new IllegalArgumentException("Decoded preset text is oversized.");return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        }catch (java.nio.charset.CharacterCodingException invalid) {throw new IllegalArgumentException("Encoded preset text is not valid UTF-8.", invalid);}
    }
    private static String encode(String text) {return java.util.Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));}
    private static boolean supplementary(String text) {return text.codePoints().anyMatch(code -> code > 0xffff);}
    private static ArrayList<Entry> entries(List<VariantFilterPresets.Preset> presets) {
        var entries = new ArrayList<Entry>();for (var preset : presets) {
            var entry = new Entry();entry.id = preset.id();boolean encoded = supplementary(preset.name()) || preset.expressions().stream().anyMatch(VariantFilterPresetSettings::supplementary);
            entry.encoding = encoded ? "utf8-base64" : "";entry.name = encoded ? encode(preset.name()) : preset.name();entry.expressions = new ArrayList<>(encoded ? preset.expressions().stream().map(VariantFilterPresetSettings::encode).toList() : preset.expressions());entries.add(entry);
        }return entries;
    }
    public static final class Snapshot {public List<Entry> presets = entries(VariantFilterPresets.defaults());}
    public static final class Entry {public String id = "";public String name = "";public String encoding = "";public List<String> expressions = new ArrayList<>();}
}
