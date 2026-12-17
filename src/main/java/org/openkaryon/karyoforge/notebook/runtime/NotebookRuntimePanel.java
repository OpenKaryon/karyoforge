package org.openkaryon.karyoforge.notebook.runtime;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.WrapLayout;
import com.jetbrains.python.sdk.PythonSdkUtil;

import javax.swing.*;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Local, explicit interpreter selection and metadata checks; construction is passive. */
public final class NotebookRuntimePanel extends JPanel implements Disposable {
    private final Project project;
    private final VirtualFile file;
    private final JComboBox<String> choices = new JComboBox<>();
    private final Map<String, String> paths = new LinkedHashMap<>();
    private final JLabel status = new JLabel();
    private final JButton check = new JButton("Check dependencies");
    private final JButton chooseInterpreter = new JButton("Choose executable...");
    private final JButton discover = new JButton("Discover local kernels");
    private final JButton disconnect = new JButton("Use local kernel");
    private final JLabel serverStatus = new JLabel();
    private final JLabel summary = new JLabel();
    private JupyterServerDialog.Selection remote;
    private final JComboBox<NotebookKernelSpec> kernels = new JComboBox<>();
    private List<NotebookKernelSpec> discovered = List.of();
    private NotebookKernelSpec displayedKernel;
    private String displayedServerUrl;
    private NotebookDependencyCheck pending;
    private long generation;
    private boolean disposed;
    private boolean refreshing;
    private Path displayedPath;
    private Runnable selectionChanged = () -> {};

    public NotebookRuntimePanel(Project project, VirtualFile file) {
        super(new BorderLayout());
        this.project = project;
        this.file = file;
        summary.putClientProperty("html.disable", true);
        summary.getAccessibleContext().setAccessibleName("Notebook kernel selection");
        choices.getAccessibleContext().setAccessibleName("Notebook Python interpreter");
        choices.putClientProperty("html.disable", true);
        kernels.putClientProperty("html.disable", true);
        choices.setPreferredSize(new java.awt.Dimension(JBUI.scale(300), choices.getPreferredSize().height));
        status.putClientProperty("html.disable", true);
        status.getAccessibleContext().setAccessibleName("Notebook dependency status");
        var actions = new JPanel(new WrapLayout(FlowLayout.LEADING, JBUI.scale(4), JBUI.scale(2)));
        actions.add(new JLabel("Python:"));
        actions.add(choices);
        chooseInterpreter.addActionListener(event -> {
            var descriptor = new FileChooserDescriptor(true, false, false, false, false, false);
            descriptor.setTitle("Choose Notebook Python Executable");
            VirtualFile selected = FileChooser.chooseFile(descriptor, project, null);
            if (selected != null) select(selected.getPath());
        });
        actions.add(chooseInterpreter);
        actions.add(check);
        check.addActionListener(event -> inspectRuntime(false));
        discover.addActionListener(event -> inspectRuntime(true));
        kernels.getAccessibleContext().setAccessibleName("Notebook local kernel");
        kernels.setPrototypeDisplayValue(new NotebookKernelSpec("", "A registered Jupyter kernel", ""));
        kernels.addActionListener(event -> {
            if (refreshing || !(kernels.getSelectedItem() instanceof NotebookKernelSpec spec)) return;
            cancel();
            preferences().selectKernel(file.getUrl(), spec);
            refresh();
            selectionChanged.run();
        });
        choices.addActionListener(event -> {
            if (!refreshing) select(paths.get((String) choices.getSelectedItem()));
        });
        var kernelActions = new JPanel(new WrapLayout(FlowLayout.LEADING, JBUI.scale(4), JBUI.scale(2)));
        kernelActions.add(new JLabel("Local kernel:"));
        kernelActions.add(kernels);
        kernelActions.add(discover);
        var connect = new JButton("Connect Jupyter server...");
        connect.addActionListener(event -> {
            var dialog = new JupyterServerDialog(project, preferences().serverUrl(file.getUrl()));
            if (dialog.showAndGet()) {
                cancel();
                remote = dialog.selection();
                preferences().selectServer(file.getUrl(), remote.connection().base().toString());
                refresh();
                selectionChanged.run();
            }
        });
        disconnect.addActionListener(event -> {
            cancel();
            remote = null;
            preferences().selectServer(file.getUrl(), "");
            refresh();
            selectionChanged.run();
        });
        serverStatus.putClientProperty("html.disable", true);
        serverStatus.getAccessibleContext().setAccessibleName("Notebook Jupyter connection");
        kernelActions.add(connect);
        kernelActions.add(disconnect);
        add(actions, BorderLayout.NORTH);
        add(kernelActions, BorderLayout.CENTER);
        var details = new JPanel(new BorderLayout());
        details.add(serverStatus, BorderLayout.NORTH);
        details.add(status, BorderLayout.SOUTH);
        add(details, BorderLayout.SOUTH);
        refresh();
    }

    private void select(String path) {
        cancel();
        preferences().select(file.getUrl(), path);
        discovered = List.of();
        refresh();
        selectionChanged.run();
    }

    public void setSelectionChanged(Runnable listener) { selectionChanged = listener; }

    public void refreshSelection() {
        boolean pythonChanged = !java.util.Objects.equals(displayedPath, interpreter().executable());
        if (pythonChanged || !java.util.Objects.equals(displayedKernel, selectedKernel())
                || !java.util.Objects.equals(displayedServerUrl, preferences().serverUrl(file.getUrl()))) {
            cancel();
            if (pythonChanged) discovered = List.of();
            refresh();
            selectionChanged.run();
        }
    }

    private void refresh() {
        refreshing = true;
        try {
            paths.clear();
            paths.put("Follow module SDK", null);
            paths.put("No interpreter", NotebookRuntimePreferences.NONE);
            for (var sdk : ProjectJdkTable.getInstance().getAllJdks()) {
                if (PythonSdkUtil.isPythonSdk(sdk) && !PythonSdkUtil.isRemote(sdk) && sdk.getHomePath() != null) {
                    paths.put("SDK: " + sdk.getName() + " · " + sdk.getHomePath(), sdk.getHomePath());
                }
            }
            String selected = preferences().selection(file.getUrl());
            String label = paths.entrySet().stream().filter(entry -> java.util.Objects.equals(entry.getValue(), selected))
                    .map(Map.Entry::getKey).findFirst().orElse(null);
            if (label == null) {
                label = "Selected: " + selected;
                paths.put(label, selected);
            }
            choices.setModel(new DefaultComboBoxModel<>(paths.keySet().toArray(String[]::new)));
            choices.setSelectedItem(label);
            choices.setToolTipText(com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(label));
            var interpreter = interpreter();
            displayedPath = interpreter.executable();
            check.setEnabled(interpreter.available());
            discover.setEnabled(interpreter.available());
            updateKernelChoices();
            displayedServerUrl = preferences().serverUrl(file.getUrl());
            boolean useServer = !displayedServerUrl.isEmpty();
            disconnect.setEnabled(useServer);
            choices.setEnabled(!useServer);
            chooseInterpreter.setEnabled(!useServer);
            check.setEnabled(!useServer && interpreter.available());
            discover.setEnabled(!useServer && interpreter.available());
            kernels.setEnabled(!useServer);
            serverStatus.setText(!useServer ? "" : serverConnection() == null ? "Reconnect to " + preferences().serverUrl(file.getUrl())
                    : "Server: " + remote.connection().base());
            String caption;
            String detail;
            if (useServer) {
                caption = serverConnection() == null ? "Reconnect to server" : "Server · " + remote.connection().base().getHost();
                detail = serverStatus.getText();
            } else if (!interpreter.available()) {
                caption = "Select Python";
                detail = interpreter.problem();
            } else {
                caption = displayedKernel.name().isEmpty() ? "Python · " + interpreter.description() : displayedKernel.displayName();
                detail = displayedKernel + " · " + interpreter.executable();
            }
            summary.setText(caption);
            summary.setToolTipText(com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(detail));
            summary.getAccessibleContext().setAccessibleDescription(detail);
            summary.setPreferredSize(null);
            var size = summary.getPreferredSize();
            size.width = Math.min(JBUI.scale(200), size.width);
            summary.setPreferredSize(size);
            status.setText(useServer ? "" : interpreter.available()
                    ? "Dependencies not checked. Opening this file starts no Python process." : interpreter.problem());
        } finally { refreshing = false; }
    }

    public JComponent selectionSummary() { return summary; }

    public NotebookInterpreter interpreter() { return NotebookInterpreter.resolve(project, file); }

    public NotebookKernelSpec selectedKernel() { return preferences().selectedKernel(file.getUrl()); }

    public boolean serverSelected() { return !preferences().serverUrl(file.getUrl()).isEmpty(); }
    public JupyterConnection serverConnection() {
        return remote != null && remote.connection().base().toString().equals(preferences().serverUrl(file.getUrl()))
                ? remote.connection() : null;
    }
    public String serverLanguage() { return serverConnection() == null ? "" : remote.language(); }

    private NotebookRuntimePreferences preferences() { return project.getService(NotebookRuntimePreferences.class); }

    private void updateKernelChoices() {
        var saved = selectedKernel();
        displayedKernel = saved;
        var choices = new ArrayList<NotebookKernelSpec>();
        choices.add(NotebookKernelSpec.EXACT_PYTHON);
        choices.addAll(discovered);
        var active = choices.stream().filter(spec -> spec.name().equals(saved.name())).findFirst().orElse(saved);
        if (active == saved && !choices.contains(saved)) choices.add(saved);
        boolean wasRefreshing = refreshing;
        refreshing = true;
        try {
            kernels.setModel(new DefaultComboBoxModel<>(choices.toArray(NotebookKernelSpec[]::new)));
            kernels.setSelectedItem(active);
        } finally { refreshing = wasRefreshing; }
    }

    private void inspectRuntime(boolean findKernels) {
        cancel();
        var interpreter = interpreter();
        if (!interpreter.available()) { status.setText(interpreter.problem()); return; }
        long expected = generation;
        var operation = pending = new NotebookDependencyCheck();
        if (file.getParent() == null || !file.isInLocalFileSystem()) {
            pending = null;
            status.setText("Local runtime checks require a local notebook directory.");
            return;
        }
        Path directory = Path.of(file.getParent().getPath());
        boolean registered = !selectedKernel().name().isEmpty();
        check.setEnabled(false);
        discover.setEnabled(false);
        status.setText(findKernels ? "Reading local kernelspec metadata..." : "Checking package metadata in the selected Python...");
        Thread.ofPlatform().daemon(true).name("notebook-runtime-probe").start(() -> {
            List<NotebookKernelSpec> choices = null;
            String result;
            try {
                if (findKernels) {
                    choices = operation.discover(interpreter.executable(), directory, NotebookDependencyCheck.PROBE_TIMEOUT);
                    result = choices.isEmpty() ? "No supported registered local kernels found."
                            : "Found " + choices.size() + " registered local kernels. Choose one to use on Run.";
                } else {
                    result = operation.run(interpreter.executable(), directory, NotebookDependencyCheck.PROBE_TIMEOUT).summary(registered);
                }
            } catch (Exception failure) {
                result = (findKernels ? "Local kernel discovery failed: " : "Dependency check failed: ") + failure.getMessage();
            } finally { operation.close(); }
            String message = result;
            var found = choices;
            ApplicationManager.getApplication().invokeLater(() -> {
                if (disposed || project.isDisposed() || expected != generation) return;
                pending = null;
                check.setEnabled(interpreter().available());
                discover.setEnabled(interpreter().available());
                if (found != null) {
                    discovered = found;
                    updateKernelChoices();
                }
                status.setText(message);
            });
        });
    }

    private void cancel() {
        generation++;
        if (pending != null) pending.close();
        pending = null;
    }

    @Override public void dispose() { disposed = true; remote = null; cancel(); }
}
