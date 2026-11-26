package org.openkaryon.karyoforge.remote;

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import java.util.UUID;

final class RemoteHostDialog extends DialogWrapper {
    private final UUID id;
    private final JBTextField name = new JBTextField(28);
    private final JBTextField host = new JBTextField(28);
    private final JBTextField port = new JBTextField("22", 28);
    private final JBTextField user = new JBTextField(28);
    private final TextFieldWithBrowseButton executable = fileField("Choose the OpenSSH Executable");
    private final TextFieldWithBrowseButton identity = fileField("Choose the Existing SSH Identity File");
    private final TextFieldWithBrowseButton knownHosts = fileField("Choose the SSH Known-Hosts File");
    private final JBTextField workingDirectory = new JBTextField("/", 28);

    RemoteHostDialog(JComponent parent, @Nullable RemoteHostProfile profile) {
        super(parent, true);
        id = profile == null ? UUID.randomUUID() : profile.id();
        setTitle(profile == null ? "Add Remote Host" : "Edit Remote Host");
        setOKButtonText("Save Profile");
        executable.setText("ssh");
        if (profile != null) {
            name.setText(profile.name());
            host.setText(profile.host());
            port.setText(Integer.toString(profile.port()));
            user.setText(profile.user());
            executable.setText(profile.executable());
            if (profile.identity() != null) identity.setText(profile.identity().toString());
            if (profile.knownHosts() != null) knownHosts.setText(profile.knownHosts().toString());
            workingDirectory.setText(profile.workingDirectory());
        }
        init();
    }

    RemoteHostProfile profile() {
        try {
            return new RemoteHostProfile(id, name.getText(), host.getText(), Integer.parseInt(port.getText().strip()),
                    user.getText(), executable.getText(), RemoteHosts.pathOrNull(identity.getText()),
                    RemoteHosts.pathOrNull(knownHosts.getText()), workingDirectory.getText());
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("Enter a numeric SSH port.");
        }
    }

    @Override protected @Nullable ValidationInfo doValidate() {
        try {
            profile();
            return null;
        } catch (IllegalArgumentException invalid) {
            return new ValidationInfo(invalid.getMessage());
        }
    }

    @Override protected JComponent createCenterPanel() {
        return FormBuilder.createFormBuilder()
                .addLabeledComponent("Profile name", name)
                .addLabeledComponent("Host or SSH alias", host)
                .addLabeledComponent("Port", port)
                .addLabeledComponent("User (optional)", user)
                .addLabeledComponent("OpenSSH executable", executable)
                .addLabeledComponent("SSH identity file (optional)", identity)
                .addLabeledComponent("Known-hosts file (optional)", knownHosts)
                .addLabeledComponent("Remote working directory", workingDirectory)
                .getPanel();
    }

    @Override public JComponent getPreferredFocusedComponent() { return name; }

    private static TextFieldWithBrowseButton fileField(String title) {
        var field = new TextFieldWithBrowseButton();
        field.addBrowseFolderListener(null, FileChooserDescriptorFactory.singleFile().withTitle(title));
        return field;
    }
}
