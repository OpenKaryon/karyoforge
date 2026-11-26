package org.openkaryon.karyoforge.notebook.runtime;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.util.ui.FormBuilder;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

final class JupyterServerDialog extends DialogWrapper {
    record Selection(JupyterConnection connection, String language) {}
    private record Existing(String id, String name) {
        @Override public String toString() { return id.isEmpty() ? "Start a new kernel" : id + " · " + name; }
    }

    private final JTextField url = new JTextField(34);
    private final JPasswordField token = new JPasswordField(34);
    private final JTextField ca = new JTextField(34);
    private final JTextField directory = new JTextField(34);
    private final JComboBox<NotebookKernelSpec> specs = new JComboBox<>();
    private final JComboBox<Existing> existing = new JComboBox<>();
    private final JButton discover = new JButton("Load kernels from server");
    private final JLabel status = new JLabel(" ");
    private boolean disposed;
    private boolean loading;
    private Selection selection;

    JupyterServerDialog(Project project, String previousUrl) {
        super(project);
        setTitle("Connect Jupyter Server");
        url.setText(previousUrl);
        specs.addItem(new NotebookKernelSpec("python3", "Python 3", "python"));
        existing.addItem(new Existing("", ""));
        existing.addActionListener(event -> updateEnabled());
        discover.addActionListener(event -> load());
        token.getAccessibleContext().setAccessibleName("Jupyter authentication token");
        specs.getAccessibleContext().setAccessibleName("Server kernelspec");
        existing.getAccessibleContext().setAccessibleName("Existing server kernel");
        status.putClientProperty("html.disable", true);
        init();
        var reset = new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent event) { resetTargets(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent event) { resetTargets(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent event) { resetTargets(); }
        };
        for (var field : List.of(url, token, ca)) field.getDocument().addDocumentListener(reset);
    }

    @Override protected @Nullable JComponent createCenterPanel() {
        return FormBuilder.createFormBuilder()
                .addLabeledComponent("Server base URL", url)
                .addLabeledComponent("Authentication token", token)
                .addLabeledComponent("Trusted CA PEM file (optional)", ca)
                .addComponent(discover)
                .addLabeledComponent("Session", existing)
                .addLabeledComponent("Server kernelspec", specs)
                .addLabeledComponent("Server working directory", directory)
                .addComponent(status).getPanel();
    }

    Selection selection() { return selection; }

    private JupyterConnection connection() {
        char[] secret = token.getPassword();
        try {
            if (secret.length == 0) throw new IllegalArgumentException("Enter the server authentication token.");
            var spec = (NotebookKernelSpec) specs.getSelectedItem();
            var target = (Existing) existing.getSelectedItem();
            Path file = ca.getText().isBlank() ? null : Path.of(ca.getText().strip()).toAbsolutePath();
            return new JupyterConnection(url.getText(), new String(secret), file, spec == null ? null : spec.name(),
                    target == null ? null : target.id(), directory.getText());
        } finally { Arrays.fill(secret, (char) 0); }
    }

    private void load() {
        JupyterConnection credentials;
        try { credentials = connection(); }
        catch (IllegalArgumentException invalid) { showError(invalid.getMessage()); return; }
        var modality = com.intellij.openapi.application.ModalityState.current();
        loading = true;
        updateEnabled();
        status.setText("Reading server kernels and registrations...");
        Thread.ofVirtual().name("jupyter-server-discovery").start(() -> {
            try (var client = new JupyterServerClient(credentials)) {
                var specsTask = client.kernelSpecs();
                var kernelsTask = client.kernels();
                List<NotebookKernelSpec> found = specsTask.join();
                var running = kernelsTask.join();
                var entries = new java.util.ArrayList<Existing>();
                entries.add(new Existing("", ""));
                for (var item : running) {
                    var value = item.getAsJsonObject();
                    entries.add(new Existing(JupyterServerClient.string(value, "id"), JupyterServerClient.string(value, "name")));
                }
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (disposed) return;
                    specs.setModel(new DefaultComboBoxModel<>(found.toArray(NotebookKernelSpec[]::new)));
                    existing.setModel(new DefaultComboBoxModel<>(entries.toArray(Existing[]::new)));
                    status.setText("Server kernels and registrations loaded.");
                    loading = false;
                    updateEnabled();
                }, modality);
            } catch (Exception failure) {
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (disposed) return;
                    loading = false;
                    updateEnabled();
                    Throwable reason = failure instanceof java.util.concurrent.CompletionException ? failure.getCause() : failure;
                    if (reason != null && reason.getMessage() != null && reason.getMessage().startsWith("Jupyter request rejected")) {
                        showError(reason.getMessage());
                    } else showError("Could not load Jupyter kernels. Check the URL, token and TLS trust.");
                }, modality);
            }
        });
    }

    private void resetTargets() {
        if (disposed || loading) return;
        specs.setModel(new DefaultComboBoxModel<>(new NotebookKernelSpec[]{new NotebookKernelSpec("python3", "Python 3", "python")}));
        existing.setModel(new DefaultComboBoxModel<>(new Existing[]{new Existing("", "")}));
        status.setText(" ");
        updateEnabled();
    }

    private void updateEnabled() {
        var target = (Existing) existing.getSelectedItem();
        boolean create = target == null || target.id().isEmpty();
        for (var control : List.of(url, token, ca, discover, existing)) control.setEnabled(!loading);
        specs.setEnabled(!loading && create);
        directory.setEnabled(!loading && create);
        setOKActionEnabled(!loading && (!create || specs.getItemCount() > 0));
    }

    private void showError(String message) { status.setText(message); }

    @Override protected void doOKAction() {
        try {
            JupyterConnection connection = connection();
            var target = (Existing) existing.getSelectedItem();
            var spec = (NotebookKernelSpec) specs.getSelectedItem();
            if (target != null && !target.id().isEmpty()) {
                spec = null;
                for (int index = 0; index < specs.getItemCount(); index++) {
                    if (target.name().equals(specs.getItemAt(index).name())) { spec = specs.getItemAt(index); break; }
                }
            }
            selection = new Selection(connection, spec == null ? "" : spec.language());
            super.doOKAction();
        } catch (IllegalArgumentException invalid) { showError(invalid.getMessage()); }
    }

    @Override protected void dispose() {
        disposed = true;
        token.setText("");
        super.dispose();
    }
}
