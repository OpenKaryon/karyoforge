package org.openkaryon.karyoforge.settings;

import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import org.jetbrains.annotations.NotNull;

import javax.swing.JComponent;

public final class RunSettingsConfigurable implements SearchableConfigurable {
    private JBCheckBox projectFiles;
    private JBCheckBox temporaryLimit;

    @Override
    public @NotNull String getId() {
        return "org.openkaryon.karyoforge.settings.runs";
    }

    @Override
    public String getDisplayName() {
        return "Run Configurations";
    }

    @Override
    public JComponent createComponent() {
        projectFiles = new JBCheckBox("Store new saved run configurations in project files");
        temporaryLimit = new JBCheckBox("Keep up to 25 temporary run configurations");
        var panel = FormBuilder.createFormBuilder()
                .addComponent(projectFiles)
                .addComponent(new JBLabel("Uses .run files for eligible new configurations."))
                .addSeparator()
                .addComponent(temporaryLimit)
                .addComponent(new JBLabel("Raises the IDE-wide default from 5. Custom limits are preserved."))
                .getPanel();
        reset();
        return panel;
    }

    @Override
    public boolean isModified() {
        if (projectFiles == null) return false;
        var state = RunPreferences.getInstance().getState();
        return projectFiles.isSelected() != state.storeInProject
                || temporaryLimit.isSelected() != state.increaseTemporaryLimit;
    }

    @Override
    public void apply() {
        if (isModified()) {
            RunPreferences.getInstance().apply(projectFiles.isSelected(), temporaryLimit.isSelected());
        }
    }

    @Override
    public void reset() {
        if (projectFiles == null) return;
        var state = RunPreferences.getInstance().getState();
        projectFiles.setSelected(state.storeInProject);
        temporaryLimit.setSelected(state.increaseTemporaryLimit);
    }

    @Override
    public void disposeUIResources() {
        projectFiles = null;
        temporaryLimit = null;
    }
}
