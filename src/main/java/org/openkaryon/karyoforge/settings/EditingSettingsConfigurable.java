package org.openkaryon.karyoforge.settings;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import org.jetbrains.annotations.NotNull;

import javax.swing.JComponent;

public final class EditingSettingsConfigurable implements SearchableConfigurable {
    private JBCheckBox hideHub;
    private JBCheckBox quietAuxiliaryFiles;
    private JBCheckBox spelling;
    private JBCheckBox pythonSyntax;
    private JBCheckBox skipCatalogue;

    @Override
    public @NotNull String getId() {
        return "org.openkaryon.karyoforge.settings";
    }

    @Override
    public String getDisplayName() {
        return "KaryoForge";
    }

    @Override
    public JComponent createComponent() {
        spelling = new JBCheckBox("Enable spell checking");
        pythonSyntax = new JBCheckBox("Use syntax highlighting without background Python inspections");
        skipCatalogue = new JBCheckBox("Defer pip catalogue until manual refresh");
        hideHub = new JBCheckBox("Hide the JetBrains AI button on the main toolbar when installed");
        quietAuxiliaryFiles = new JBCheckBox("Reduce style and unused-code warnings in scratch and generated files");
        var component = FormBuilder.createFormBuilder()
                .addComponent(spelling)
                .addComponent(new JBLabel("<html>Applies to all projects using your existing inspection profile.<br>"
                        + "Turn this off to hide spelling underlines without changing that profile.</html>"))
                .addComponent(pythonSyntax)
                .addComponent(new JBLabel("<html>Keep syntax errors, completion and navigation. Explicit file levels take priority.</html>"))
                .addComponent(skipCatalogue)
                .addComponent(new JBLabel("<html>Installed packages and explicit pip commands remain available.<br>"
                        + "In standalone KaryoForge, use Refresh in Python Packages to load the catalogue on demand.</html>"))
                .addComponent(quietAuxiliaryFiles)
                .addComponent(new JBLabel("<html>Also applies to plain text and unknown types. Source files keep their inspections.</html>"))
                .addComponent(hideHub)
                .getPanel();
        reset();
        return component;
    }

    @Override
    public boolean isModified() {
        if (spelling == null) return false;
        var preferences = EditorPreferences.getInstance();
        return hideHub.isSelected() != preferences.isHideJetBrainsAiToolbarEnabled()
                || quietAuxiliaryFiles.isSelected() != preferences.isReduceInspectionNoiseEnabled()
                || spelling.isSelected() != preferences.isSpellingEnabled()
                || pythonSyntax.isSelected() != preferences.isLightweightPythonAnalysisEnabled()
                || skipCatalogue.isSelected() != preferences.isPackageCatalogueDeferred();
    }

    @Override
    public void apply() {
        if (!isModified()) {
            return;
        }
        var preferences = EditorPreferences.getInstance();
        preferences.setSpellingEnabled(spelling.isSelected());
        preferences.setLightweightPythonAnalysisEnabled(pythonSyntax.isSelected());
        preferences.setPackageCatalogueDeferred(skipCatalogue.isSelected());
        preferences.setReduceInspectionNoiseEnabled(quietAuxiliaryFiles.isSelected());
        preferences.setHideJetBrainsAiToolbarEnabled(hideHub.isSelected());
        AiToolbarDefaults.getInstance().apply();
        for (var project : ProjectManager.getInstance().getOpenProjects()) {
            if (!project.isDisposed()) {
                DaemonCodeAnalyzer.getInstance(project).restart();
            }
        }
    }

    @Override
    public void reset() {
        if (spelling != null) {
            var preferences = EditorPreferences.getInstance();
            hideHub.setSelected(preferences.isHideJetBrainsAiToolbarEnabled());
            quietAuxiliaryFiles.setSelected(preferences.isReduceInspectionNoiseEnabled());
            spelling.setSelected(preferences.isSpellingEnabled());
            pythonSyntax.setSelected(preferences.isLightweightPythonAnalysisEnabled());
            skipCatalogue.setSelected(preferences.isPackageCatalogueDeferred());
        }
    }

    @Override
    public void disposeUIResources() {
        hideHub = null;
        quietAuxiliaryFiles = null;
        spelling = null;
        pythonSyntax = null;
        skipCatalogue = null;
    }
}
