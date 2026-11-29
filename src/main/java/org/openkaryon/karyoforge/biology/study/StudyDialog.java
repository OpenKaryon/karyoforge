package org.openkaryon.karyoforge.biology.study;

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.nio.file.Path;

final class StudyDialog extends DialogWrapper {
    final JComboBox<StudyTemplate> template = new JComboBox<>(StudyTemplate.values());
    final TextFieldWithBrowseButton parent = new TextFieldWithBrowseButton();
    final JBTextField name = new JBTextField("new-study", 28);

    StudyDialog(Project project) {
        super(project);
        setTitle("New KaryoForge Study");
        setOKButtonText("Create Study");
        template.getAccessibleContext().setAccessibleName("Study template");
        parent.getTextField().getAccessibleContext().setAccessibleName("Study parent folder");
        name.getAccessibleContext().setAccessibleName("Study folder name");
        if (project.getBasePath() != null) parent.setText(project.getBasePath());
        parent.addBrowseFolderListener(project, FileChooserDescriptorFactory.singleDir().withTitle("Choose the Study Parent Folder"));
        init();
    }

    record Choice(Path parent, String name, StudyTemplate template) {}

    Choice choice() {
        if (!StudyScaffold.validName(name.getText())) throw new IllegalArgumentException("Choose a simple new folder name.");
        if (parent.getText().isBlank()) throw new IllegalArgumentException("Choose an existing local parent folder.");
        Path path = Path.of(parent.getText());
        if (!path.isAbsolute()) throw new IllegalArgumentException("Choose an absolute local parent folder.");
        return new Choice(path, name.getText(), (StudyTemplate) template.getSelectedItem());
    }

    @Override protected @Nullable ValidationInfo doValidate() {
        try { choice(); return null; }
        catch (IllegalArgumentException failure) { return new ValidationInfo(failure.getMessage()); }
    }

    @Override protected JComponent createCenterPanel() {
        return FormBuilder.createFormBuilder()
                .addLabeledComponent("Study template", template)
                .addLabeledComponent("Existing parent folder", parent)
                .addLabeledComponent("New folder name", name)
                .addComponent(new JLabel("Creates example files only. Tools and execution are chosen separately."))
                .getPanel();
    }

    @Override public JComponent getPreferredFocusedComponent() { return name; }
}
