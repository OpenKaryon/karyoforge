package org.openkaryon.karyoforge.remote;

import org.openkaryon.karyoforge.run.EnvironmentVariablesEditor;
import com.intellij.execution.filters.TextConsoleBuilderFactory;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessListener;
import com.intellij.execution.ui.ConsoleView;
import com.intellij.execution.ui.ConsoleViewContentType;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.UUID;

/** Opening or editing the panel is local; only explicit command/probe actions start SSH. */
final class RemoteToolWindowPanel extends JPanel implements Disposable {
    private final Project project;
    private final org.openkaryon.karyoforge.usage.UsageUi.Retention usage;
    private final ConsoleView console;
    private final ComboBox<RemoteHostProfile> profiles = new ComboBox<>();
    private final JBTextField directory = field("remoteWorkingDirectory", "");
    private final JBTextField command = field("remoteCommand", "python3 --version");
    private final JBTextField python = field("remotePythonCommand", "python3");
    private final JBTextField r = field("remoteRCommand", "Rscript");
    private final EnvironmentVariablesEditor environment = new EnvironmentVariablesEditor();
    private final JBLabel status = new JBLabel("Select a saved SSH host. Connections require an explicit action.");
    private final JButton run = button("Run SSH", "remoteRunSsh", () -> execute(RemoteToolCommands.Kind.COMMAND));
    private final JButton probePython = button("Probe Python", "remoteProbePython", () -> execute(RemoteToolCommands.Kind.PYTHON));
    private final JButton probeR = button("Probe R", "remoteProbeR", () -> execute(RemoteToolCommands.Kind.R));
    private final JButton stop = button("Stop", "remoteStop", this::stop);
    private volatile ManagedSshProcessHandler active;
    private volatile boolean disposed;
    private boolean reloading;

    RemoteToolWindowPanel(Project project) {
        super(new BorderLayout(0, 6));
        this.project = project;
        usage = org.openkaryon.karyoforge.usage.UsageUi.getInstance(project).retain(org.openkaryon.karyoforge.usage.UsageCatalog.Capability.REMOTE_HPC);
        setName("karyoforgeRemotePanel");
        profiles.setName("remoteHostProfile");
        profiles.getAccessibleContext().setAccessibleName("Remote host profile");
        var renderer = new DefaultListCellRenderer();
        renderer.putClientProperty("html.disable", true);
        profiles.setRenderer(renderer);
        status.setName("remoteStatus");
        status.putClientProperty("html.disable", true);
        environment.setName("remoteEnvironment");
        environment.setPassParentEnvs(true);
        console = TextConsoleBuilderFactory.getInstance().createBuilder(project).getConsole();
        Disposer.register(this, console);

        var hosts = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        hosts.add(button("Configure hosts", "remoteConfigureHosts", () -> {
            ShowSettingsUtil.getInstance().editConfigurable(this, new RemoteHostsConfigurable());
            reloadProfiles();
        }));
        hosts.add(button("Reload profiles", "remoteReloadProfiles", this::reloadProfiles));
        var actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        for (var item : new JButton[]{run, probePython, probeR, stop}) actions.add(item);
        var hint = new JBLabel("Environment inheritance uses the remote host; files and tools must already exist there.");
        var form = FormBuilder.createFormBuilder()
                .addLabeledComponent("Saved SSH host", profiles)
                .addComponent(hosts)
                .addLabeledComponent("Remote working directory (profile default if empty)", directory)
                .addLabeledComponent("Command and arguments", command)
                .addLabeledComponent("Python command", python)
                .addLabeledComponent("R command", r)
                .addComponent(environment)
                .addComponent(hint)
                .addComponent(actions)
                .getPanel();
        var output = new JPanel(new BorderLayout());
        output.add(console.getComponent(), BorderLayout.CENTER);
        var toolbar = ActionManager.getInstance().createActionToolbar("KaryoForgeRemoteConsole",
                new DefaultActionGroup(console.createConsoleActions()), false);
        toolbar.setTargetComponent(output);
        output.add(toolbar.getComponent(), BorderLayout.WEST);
        var split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JBScrollPane(form), output);
        split.setResizeWeight(0.55);
        add(split, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        profiles.addActionListener(event -> {
            if (reloading) return;
            var selected = selectedProfile();
            directory.setText(selected == null ? "" : selected.workingDirectory());
            selectionStatus();
            updateButtons();
        });
        reloadProfiles();
    }

    private static JBTextField field(String name, String text) {
        var field = new JBTextField(text);
        field.setName(name);
        return field;
    }

    private static JButton button(String title, String name, Runnable action) {
        var button = new JButton(title);
        button.setName(name);
        button.addActionListener(event -> action.run());
        return button;
    }

    private RemoteHostProfile selectedProfile() { return (RemoteHostProfile) profiles.getSelectedItem(); }

    private void reloadProfiles() {
        UUID selected = selectedProfile() == null ? null : selectedProfile().id();
        String previousDirectory = directory.getText();
        var entries = RemoteHosts.getInstance().profiles();
        reloading = true;
        try {
            profiles.setModel(new DefaultComboBoxModel<>(entries.toArray(RemoteHostProfile[]::new)));
            profiles.setSelectedItem(entries.stream().filter(p -> p.id().equals(selected)).findFirst().orElse(null));
            directory.setText(selectedProfile() == null ? "" : previousDirectory);
        } finally { reloading = false; }
        selectionStatus();
        updateButtons();
    }

    private void selectionStatus() {
        if (active != null && !active.isProcessTerminated()) return;
        var selected = selectedProfile();
        status.setText(selected == null ? "Select a saved SSH host. Connections require an explicit action."
                : "Ready on " + selected.name() + ". Connections require an explicit action.");
    }

    private void updateButtons() {
        boolean busy = active != null && !active.isProcessTerminated();
        usage.setRequired(active != null);
        boolean ready = !disposed && selectedProfile() != null && !busy;
        run.setEnabled(ready);
        probePython.setEnabled(ready);
        probeR.setEnabled(ready);
        stop.setEnabled(!disposed && busy);
    }

    private Path localDirectory() {
        String base = project.getBasePath();
        return base != null && Files.isDirectory(Path.of(base)) ? Path.of(base) : null;
    }

    private void execute(RemoteToolCommands.Kind kind) {
        try {
            if (disposed || project.isDisposed()) throw new IllegalStateException("The remote console is closed.");
            if (!TrustedProjects.isProjectTrusted(project)) throw new IllegalStateException("Trust this project before running remote tools.");
            if (active != null && !active.isProcessTerminated()) throw new IllegalStateException("Stop or finish the current remote command first.");
            String text = switch (kind) { case COMMAND -> command.getText(); case PYTHON -> python.getText(); case R -> r.getText(); };
            var plan = RemoteToolCommands.prepare(selectedProfile(), localDirectory(), directory.getText(), text, kind,
                    new LinkedHashMap<>(environment.getEnvs()), environment.isPassParentEnvs());
            var handler = ManagedSshProcessHandler.create(project, plan);
            active = handler;
            console.clear();
            console.attachToProcess(handler);
            handler.addProcessListener(new ProcessListener() {
                @Override public void processTerminated(ProcessEvent event) {
                    ApplicationManager.getApplication().invokeLater(() -> {
                        if (disposed || active != handler) return;
                        boolean confirmed = handler.getUserData(ManagedSshProcessHandler.REMOTE_CLEANUP).getNow(false);
                        status.setText((confirmed ? "Finished " + kind.label : "Remote state unknown")
                                + " (exit code " + event.getExitCode() + ").");
                        updateButtons();
                    });
                }
            });
            status.setText("Running " + kind.label + " on " + plan.profile().name() + ".");
            updateButtons();
            handler.startNotify();
            if (kind != RemoteToolCommands.Kind.COMMAND) enforceProbeDeadline(handler);
        } catch (Exception failure) {
            String message = RemoteRequestProcess.safe(failure.getMessage());
            status.setText(message);
            console.print(message + "\n", ConsoleViewContentType.ERROR_OUTPUT);
            updateButtons();
        }
    }

    private void enforceProbeDeadline(ManagedSshProcessHandler handler) {
        Thread.ofVirtual().name("KaryoForge remote interpreter probe deadline").start(() -> {
            if (!handler.waitFor(30_000)) {
                if (!disposed) console.print("The interpreter probe exceeded 30 seconds; cancelling its owned execution.\n",
                        ConsoleViewContentType.ERROR_OUTPUT);
                handler.requestCancellation();
            }
        });
    }

    private void stop() {
        var handler = active;
        if (handler != null && !handler.isProcessTerminated()) {
            status.setText("Cancelling the owned remote execution.");
            handler.requestCancellation();
        }
    }

    ManagedSshProcessHandler activeProcess() { return active; }

    @Override public void dispose() {
        disposed = true;
        com.intellij.openapi.util.Disposer.dispose(usage);
        var handler = active;
        if (handler != null && !handler.isProcessTerminated()) handler.requestCancellation();
    }
}
