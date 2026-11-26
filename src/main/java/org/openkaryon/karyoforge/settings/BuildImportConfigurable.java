package org.openkaryon.karyoforge.settings;

import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import org.jetbrains.annotations.NotNull;

import javax.swing.JComponent;

public final class BuildImportConfigurable implements SearchableConfigurable {
    private JBCheckBox explicit;

    @Override
    public @NotNull String getId() {
        return "org.openkaryon.karyoforge.settings.buildImports";
    }

    @Override
    public String getDisplayName() {
        return "Build Tool Imports";
    }

    @Override
    public JComponent createComponent() {
        explicit = new JBCheckBox("Require explicit import and reload");
        var panel = FormBuilder.createFormBuilder()
                .addComponent(explicit)
                .addComponent(new JBLabel("Applies to Gradle and Maven projects in this IDE profile."))
                .getPanel();
        reset();
        return panel;
    }

    @Override
    public boolean isModified() {
        return explicit != null && explicit.isSelected() != BuildImportPreferences.getInstance().requiresExplicitImport();
    }

    @Override
    public void apply() {
        if (isModified()) BuildImportPreferences.getInstance().apply(explicit.isSelected());
    }

    @Override
    public void reset() {
        if (explicit != null) explicit.setSelected(BuildImportPreferences.getInstance().requiresExplicitImport());
    }

    @Override
    public void disposeUIResources() {
        explicit = null;
    }
}
