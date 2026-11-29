package org.openkaryon.karyoforge.languages.nextflow;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.execution.ParametersListUtil;
import com.intellij.util.ui.FormBuilder;
import com.redhat.devtools.lsp4ij.LanguageServerManager;
import org.jetbrains.annotations.NotNull;

import javax.swing.JComponent;
import javax.swing.JPanel;
import java.util.Arrays;

public final class NextflowServerConfigurable implements SearchableConfigurable {
    private JBTextField commandField;

    @Override public @NotNull String getId() { return "org.openkaryon.karyoforge.settings.nextflow"; }
    @Override public String getDisplayName() { return "Nextflow"; }

    @Override
    public JComponent createComponent() {
        commandField = new JBTextField();
        reset();
        return FormBuilder.createFormBuilder()
                .addLabeledComponent("Language server command", commandField)
                .addTooltip("Example: java -jar \"C:/tools/nextflow/language-server-all.jar\". Leave blank for syntax highlighting only.")
                .addComponentFillVertically(new JPanel(), 0)
                .getPanel();
    }

    @Override
    public boolean isModified() {
        return commandField != null && !commandField.getText().strip().equals(NextflowServerSettings.getInstance().command());
    }

    @Override
    public void apply() throws ConfigurationException {
        if (!isModified()) return;

        try { applyCommand(commandField.getText()); }
        catch (IllegalArgumentException invalid) { throw new ConfigurationException(invalid.getMessage()); }
    }

    public static void applyCommand(String value) {
        String command = value.strip();
        var arguments = ParametersListUtil.parse(command);
        if (!command.isEmpty() && (arguments.isEmpty() || arguments.getFirst().isBlank())) {
            throw new IllegalArgumentException("Enter an executable followed by its arguments.");
        }

        NextflowServerSettings.getInstance().setCommand(command);
        for (var project : ProjectManager.getInstance().getOpenProjects()) {
            if (project.isDisposed()) continue;
            var manager = LanguageServerManager.getInstance(project);
            if (command.isEmpty()) {
                var options = new LanguageServerManager.StopOptions().setWillDisable(false);
                manager.stop(NextflowServerFactory.ID, options);
            } else if (TrustedProjects.isProjectTrusted(project)
                    && Arrays.stream(FileEditorManager.getInstance(project).getOpenFiles())
                            .anyMatch(NextflowServerMatcher::isLocalNextflowFile)) {
                var options = new LanguageServerManager.StartOptions().setForceRestart(true);
                manager.start(NextflowServerFactory.ID, options);
            }
        }
    }

    @Override
    public void reset() {
        if (commandField != null) commandField.setText(NextflowServerSettings.getInstance().command());
    }

    @Override public JComponent getPreferredFocusedComponent() { return commandField; }
    @Override public void disposeUIResources() { commandField = null; }
}
