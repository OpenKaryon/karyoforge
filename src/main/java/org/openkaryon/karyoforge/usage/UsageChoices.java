package org.openkaryon.karyoforge.usage;

import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;

import javax.swing.*;
import java.awt.*;
import java.util.*;

/** Shared literal controls for the wizard and native application/project settings. */
final class UsageChoices {
    final Map<UsageCatalog.Role, JBCheckBox> roles = new LinkedHashMap<>();
    final Map<UsageCatalog.Module, JBCheckBox> modules = new LinkedHashMap<>();
    final Map<UsageCatalog.Focus, JBCheckBox> languages = new LinkedHashMap<>();
    final Map<UsageCatalog.Capability, JComboBox<String>> overrides = new LinkedHashMap<>();
    final JPanel rolePanel = column();
    final JPanel detailPanel = column();
    private UsageSelection original;

    UsageChoices(UsageSelection selection) {
        rolePanel.add(text("Choose one or more ways to work. General editing is a useful offline default. Languages and optional modules are selected separately."));
        for (var role : UsageCatalog.Role.values()) {
            var box = check(role.label(), "Role " + role.label()); roles.put(role, box); rolePanel.add(box);
        }
        detailPanel.add(text("Optional modules are independent of roles. Bioinformatics is an optional specialization; no module is selected automatically."));
        for (var module : UsageCatalog.Module.values()) {
            var box = check(module.label(), "Module " + module.label()); modules.put(module, box); detailPanel.add(box);
        }
        detailPanel.add(text("Language focuses: choose only the languages you want recommended. ML recommends Python; the choice remains yours."));
        var grid = new JPanel(new GridLayout(0, 3, JBUI.scale(10), JBUI.scale(4)));
        for (var language : UsageCatalog.Focus.values()) {
            var box = check(language.label(), "Language " + language.label()); languages.put(language, box); grid.add(box);
        }
        grid.setMaximumSize(new Dimension(Integer.MAX_VALUE, grid.getPreferredSize().height)); detailPanel.add(grid);
        detailPanel.add(text("Manual workflow preferences override role recommendations. Common file controls and active work remain available."));
        for (var capability : UsageCatalog.Capability.values()) if (!UsageCatalog.COMMON.contains(capability)) {
            var picker = new JComboBox<>(new String[]{"Use preset defaults", "Show", "Hide"});
            picker.getAccessibleContext().setAccessibleName("Workflow override " + capability.label());
            overrides.put(capability, picker);
            var row = new JPanel(new BorderLayout(8, 0)); var label = new JLabel(capability.label()); label.setLabelFor(picker);
            row.add(label, BorderLayout.CENTER); row.add(picker, BorderLayout.EAST);
            row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height)); detailPanel.add(row);
        }
        reset(selection);
    }

    void reset(UsageSelection selection) {
        original = selection;
        roles.forEach((entry, box) -> box.setSelected(selection.roles().contains(entry.id())));
        modules.forEach((entry, box) -> box.setSelected(selection.modules().contains(entry.id())));
        languages.forEach((entry, box) -> box.setSelected(selection.languages().contains(entry.id())));
        overrides.forEach((entry, picker) -> {
            Boolean value = selection.overrides().get(entry.id()); picker.setSelectedIndex(value == null ? 0 : value ? 1 : 2);
        });
    }

    UsageSelection selection() {
        var manual = new LinkedHashMap<>(original.overrides());
        overrides.forEach((entry, picker) -> {
            manual.remove(entry.id()); if (picker.getSelectedIndex() != 0) manual.put(entry.id(), picker.getSelectedIndex() == 1);
        });
        return new UsageSelection(selected(original.roles(), roles), selected(original.modules(), modules), selected(original.languages(), languages), manual);
    }

    private static <T extends UsageCatalog.Entry> Set<String> selected(Set<String> original, Map<T, JBCheckBox> controls) {
        var selected = new LinkedHashSet<>(original);
        controls.forEach((entry, box) -> { selected.remove(entry.id()); if (box.isSelected()) selected.add(entry.id()); });
        return selected;
    }

    void setEnabled(boolean enabled) {
        roles.values().forEach(c -> c.setEnabled(enabled)); modules.values().forEach(c -> c.setEnabled(enabled));
        languages.values().forEach(c -> c.setEnabled(enabled)); overrides.values().forEach(c -> c.setEnabled(enabled));
    }

    static String preview(UsageSelection selected) {
        var result = new StringBuilder("Always available: CSV/TSV, Markdown, Jupyter notebooks, sequence and variant file views.\nNotebook execution remains explicit and requires a selected runtime.\n\nRecommended workflows:\n");
        var request = new CapabilityResolver.Request(selected, null, Set.of(), Set.of(), Set.of());
        for (var capability : UsageCatalog.Capability.values())
            if (!UsageCatalog.COMMON.contains(capability) && CapabilityResolver.resolve(request, capability).visible()) result.append("- ").append(capability.label()).append('\n');
        result.append("\nActive work and explicitly opened files retain their controls.\n\nProvider and runtime requirements:\n");
        Set<String> loaded = new HashSet<>(); for (var plugin : PluginManagerCore.getLoadedPlugins()) loaded.add(plugin.getPluginId().getIdString());
        for (var focus : UsageCatalog.Focus.values()) if (selected.languages().contains(focus.id())) {
            result.append("- ").append(focus.label()).append(": ").append(focus.providerHint()).append('\n');
            String optional = switch (focus) {
                case R -> "R4Intellij"; case SNAKEMAKE -> "SnakeCharm";
                case NEXTFLOW, GO, RUST, C_CPP, CSHARP, PHP, FORTRAN, WDL, CWL, HASKELL, JULIA, M68K, MAKEFILE -> "com.redhat.devtools.lsp4ij";
                default -> null;
            };
            if (optional != null) result.append("  Optional editor plugin ").append(optional).append(loaded.contains(optional) ? " is loaded.\n" : " is not loaded; install or enable it separately and follow its restart instructions.\n");
        }
        if (selected.modules().contains("remote-hpc")) result.append("- Remote / HPC: select a saved SSH host and an installed OpenSSH client; Slurm needs a supported remote scheduler.\n");
        if (selected.modules().contains("containers")) result.append("- Containers: choose an installed Docker/Podman or Apptainer/Singularity runtime separately.\n");
        if (selected.modules().contains("databases")) result.append("- Databases: choose a source and a matching JDBC driver before explicitly connecting.\n");
        if (selected.modules().contains("bioinformatics")) result.append("- Bioinformatics: study scaffolds are local. Executing Nextflow or Snakemake needs its installed runtime; enhanced editing uses optional LSP4IJ or SnakeCharm providers.\n");
        result.append("\nFinish saves local preferences only. SDKs, saved runs, connections and hosts stay in their existing stores. Use Set Up Project for explicit interpreter or server configuration. Nothing is installed or started by this choice.");
        return result.toString();
    }

    static JPanel column() { var panel = new JPanel(); panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS)); panel.setBorder(JBUI.Borders.empty(8)); return panel; }
    static JBCheckBox check(String label, String name) { var box = new JBCheckBox(label); box.getAccessibleContext().setAccessibleName(name); box.setAlignmentX(Component.LEFT_ALIGNMENT); return box; }
    static JTextArea text(String value) {
        var text = new JTextArea(value) {
            @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
        };
        text.setEditable(false); text.setLineWrap(true); text.setWrapStyleWord(true);
        text.setOpaque(false); text.setFont(UIManager.getFont("Label.font")); text.setBorder(JBUI.Borders.empty(4));
        text.setMinimumSize(new Dimension(0, text.getFontMetrics(text.getFont()).getHeight()));
        text.setAlignmentX(Component.LEFT_ALIGNMENT); return text;
    }
    static JComponent scroll(JComponent panel) { var scroll = new JBScrollPane(panel); scroll.setBorder(JBUI.Borders.empty()); return scroll; }
}
