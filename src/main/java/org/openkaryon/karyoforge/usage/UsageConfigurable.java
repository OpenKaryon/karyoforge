package org.openkaryon.karyoforge.usage;

import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.openapi.project.Project;
import com.intellij.ui.components.JBCheckBox;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import java.awt.*;

/** Application Settings never derive their scope from whichever project happens to have focus. */
public class UsageConfigurable implements SearchableConfigurable {
    private final Project project;
    private final boolean projectOnly;
    UsageDraft draft;
    UsageChoices choices;
    JBCheckBox inherit;
    private JTextArea preview;
    public UsageConfigurable() { this(null, false); }
    protected UsageConfigurable(Project project, boolean projectOnly) { this.project = project; this.projectOnly = projectOnly; }
    @Override public @NotNull String getId() { return "org.openkaryon.karyoforge.usage." + (projectOnly ? "project" : "defaults"); }
    @Override public String getDisplayName() { return projectOnly ? "Project Presets & Modules" : "Presets & Modules"; }
    @Override public JComponent createComponent() {
        draft = new UsageDraft(project, projectOnly ? UsageDraft.Scope.PROJECT : UsageDraft.Scope.APPLICATION);
        choices = new UsageChoices(draft.initial); inherit = UsageChoices.check("Use application defaults for this project", "Inherit application usage defaults");
        var tabs = new JTabbedPane(); tabs.addTab("Roles", UsageChoices.scroll(choices.rolePanel));
        tabs.addTab("Languages & Modules", UsageChoices.scroll(choices.detailPanel));
        preview = UsageChoices.text(""); preview.getAccessibleContext().setAccessibleName("Usage settings preview");
        tabs.addTab("Preview", UsageChoices.scroll(preview));
        tabs.addChangeListener(event -> refreshPreview());
        inherit.addActionListener(event -> { choices.setEnabled(draft.baseline.readable() && !inherit.isSelected()); refreshPreview(); });
        var panel = new JPanel(new BorderLayout(0, 8)); panel.add(tabs, BorderLayout.CENTER);
        if (projectOnly) panel.add(inherit, BorderLayout.NORTH);
        if (!draft.baseline.readable()) panel.add(UsageChoices.text("Unsupported preference schema: existing state is retained and editing is disabled."), BorderLayout.SOUTH);
        reset(); return panel;
    }
    private void refreshPreview() {
        if (preview == null) return;
        var selected = projectOnly && inherit.isSelected() ? ApplicationUsagePreferences.getInstance().snapshot().selection() : choices.selection();
        preview.setText(UsageChoices.preview(selected)); preview.setCaretPosition(0);
    }
    @Override public boolean isModified() {
        if (choices == null || !draft.baseline.readable()) return false;
        if (projectOnly && inherit.isSelected()) return draft.baseline.projectOverride();
        return projectOnly && !draft.baseline.projectOverride() || !choices.selection().equals(draft.initial);
    }
    @Override public void apply() throws ConfigurationException {
        if (!isModified()) return;
        try { draft.apply(choices.selection(), projectOnly && inherit.isSelected()); reset(); }
        catch (IllegalStateException | java.util.ConcurrentModificationException failure) { throw new ConfigurationException(failure.getMessage()); }
    }
    @Override public void reset() {
        if (choices == null) return;
        draft = new UsageDraft(project, projectOnly ? UsageDraft.Scope.PROJECT : UsageDraft.Scope.APPLICATION);
        choices.reset(draft.initial); inherit.setSelected(!draft.baseline.projectOverride());
        inherit.setEnabled(draft.baseline.readable()); choices.setEnabled(draft.baseline.readable() && (!projectOnly || !inherit.isSelected())); refreshPreview();
    }
    @Override public void disposeUIResources() { choices = null; draft = null; inherit = null; preview = null; }
    public static final class Local extends UsageConfigurable {
        public Local(Project project) { super(project, true); }
    }
}
