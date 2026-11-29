package org.openkaryon.karyoforge.remote;

import org.openkaryon.karyoforge.run.EnvironmentVariablesEditor;
import com.intellij.execution.filters.TextConsoleBuilderFactory;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessListener;
import com.intellij.execution.ui.ConsoleView;
import com.intellij.execution.ui.ConsoleViewContentType;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.ui.table.JBTable;
import com.intellij.util.execution.ParametersListUtil;
import com.intellij.util.ui.FormBuilder;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.ListSelectionModel;
import javax.swing.Timer;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/** The timer reads workspace history only. Network requests always follow an explicit action. */
final class SlurmJobsPanel extends JPanel implements Disposable {
    private final Project project;
    private final org.openkaryon.karyoforge.usage.UsageUi.Retention usage;
    private final SlurmJobService service;
    private final ConsoleView console;
    private final ComboBox<RemoteHostProfile> profiles = new ComboBox<>();
    private final JBTextField directory = field("slurmRemoteDirectory", "");
    private final JBTextField command = field("slurmCommand", "python3 --version");
    private final JBTextField name = field("slurmSubmitName", "KaryoForge");
    private final JBTextField partition = field("slurmSubmitPartition", "");
    private final JBTextField time = field("slurmSubmitTime", "00:30:00");
    private final JBTextField cpus = field("slurmSubmitCpus", "1");
    private final JBTextField memory = field("slurmSubmitMemory", "");
    private final JBTextField logs = field("slurmSubmitLogs", "");
    private final EnvironmentVariablesEditor environment = new EnvironmentVariablesEditor();
    private final JBLabel status = new JBLabel("Select a host to submit. Saved jobs use their original host.");
    private final Jobs model = new Jobs();
    private final JBTable table = new JBTable(model);
    private final JButton submit = button("Submit Slurm", "slurmSubmit", this::submit);
    private final JButton stop = button("Stop console run", "slurmStop", this::stop);
    private final JButton refresh = button("Refresh selected job", "slurmRefresh", () -> jobAction(Operation.REFRESH));
    private final JButton cancel = button("Cancel selected job", "slurmCancel", () -> jobAction(Operation.CANCEL));
    private final JButton read = button("Read stdout / stderr", "slurmReadLogs", () -> jobAction(Operation.LOGS));
    private final Timer timer;
    private volatile SlurmProcessHandler active;
    private volatile boolean disposed;
    private boolean reloading, requesting;

    SlurmJobsPanel(Project project) {
        super(new BorderLayout(0, 6));
        this.project = project;
        usage = org.openkaryon.karyoforge.usage.UsageUi.getInstance(project).retain(org.openkaryon.karyoforge.usage.UsageCatalog.Capability.REMOTE_HPC);
        service = SlurmJobService.getInstance(project);
        setName("karyoforgeSlurmJobsPanel");
        profiles.setName("slurmHostProfile");
        profiles.getAccessibleContext().setAccessibleName("Slurm host profile");
        var renderer = new DefaultListCellRenderer();
        renderer.putClientProperty("html.disable", true);
        profiles.setRenderer(renderer);
        status.setName("slurmJobsStatus");
        status.putClientProperty("html.disable", true);
        environment.setName("slurmEnvironment");
        environment.setPassParentEnvs(true);
        console = TextConsoleBuilderFactory.getInstance().createBuilder(project).getConsole();
        Disposer.register(this, console);
        var hosts = row(button("Configure hosts", "slurmConfigureHosts", () -> {
            ShowSettingsUtil.getInstance().editConfigurable(this, new RemoteHostsConfigurable());
            reloadProfiles();
        }), button("Reload profiles", "slurmReloadProfiles", this::reloadProfiles));
        var form = FormBuilder.createFormBuilder()
                .addLabeledComponent("Saved SSH host", profiles).addComponent(hosts)
                .addLabeledComponent("Remote working directory (profile default if empty)", directory)
                .addLabeledComponent("Command and arguments", command)
                .addLabeledComponent("Slurm job name", name)
                .addLabeledComponent("Partition (cluster default if empty)", partition)
                .addLabeledComponent("Time limit", time)
                .addLabeledComponent("CPUs per task", cpus)
                .addLabeledComponent("Memory (optional)", memory)
                .addLabeledComponent("Remote log directory (optional)", logs)
                .addComponent(environment).addComponent(row(submit, stop)).getPanel();
        table.setName("slurmJobsTable");
        var literalCells = new DefaultTableCellRenderer();
        literalCells.putClientProperty("html.disable", true);
        table.setDefaultRenderer(Object.class, literalCells);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(true);
        table.getSelectionModel().addListSelectionListener(event -> updateButtons());
        var history = new JPanel(new BorderLayout(0, 4));
        history.add(new JBScrollPane(table), BorderLayout.CENTER);
        history.add(row(refresh, cancel, read), BorderLayout.SOUTH);
        var output = new JSplitPane(JSplitPane.VERTICAL_SPLIT, history, console.getComponent());
        output.setResizeWeight(0.35);
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JBScrollPane(form), output);
        split.setResizeWeight(0.42);
        add(split, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        profiles.addActionListener(event -> {
            if (reloading) return;
            var selected = selectedProfile();
            directory.setText(selected == null ? "" : selected.workingDirectory());
            updateButtons();
        });
        reloadProfiles();
        reloadJobs();
        timer = new Timer(1500, event -> reloadJobs());
        timer.start();
    }

    private static JBTextField field(String id, String value) {
        var field = new JBTextField(value);
        field.setName(id);
        return field;
    }

    private static JButton button(String title, String id, Runnable action) {
        var button = new JButton(title);
        button.setName(id);
        button.addActionListener(event -> action.run());
        return button;
    }

    private static JPanel row(JButton... buttons) {
        var row = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        for (var button : buttons) row.add(button);
        return row;
    }

    private RemoteHostProfile selectedProfile() { return (RemoteHostProfile) profiles.getSelectedItem(); }

    private void reloadProfiles() {
        UUID id = selectedProfile() == null ? null : selectedProfile().id();
        String previousDirectory = directory.getText();
        var hosts = RemoteHosts.getInstance().profiles();
        reloading = true;
        try {
            profiles.setModel(new DefaultComboBoxModel<>(hosts.toArray(RemoteHostProfile[]::new)));
            profiles.setSelectedItem(hosts.stream().filter(p -> p.id().equals(id)).findFirst().orElse(null));
            directory.setText(selectedProfile() == null ? "" : previousDirectory);
        } finally { reloading = false; }
        updateButtons();
    }

    void reloadJobs() {
        if (disposed || project.isDisposed()) return;
        var selected = selectedJob();
        var current = service.receipts();
        if (!model.entries.equals(current)) {
            model.entries = current;
            model.fireTableDataChanged();
            if (selected != null) {
                for (int index = 0; index < current.size(); index++) {
                    if (current.get(index).token().equals(selected.token())) {
                        int view = table.convertRowIndexToView(index);
                        if (view >= 0) table.setRowSelectionInterval(view, view);
                        break;
                    }
                }
            }
        }
        updateButtons();
    }

    private SlurmReceipt selectedJob() {
        int index = table.getSelectedRow();
        if (index < 0) return null;
        index = table.convertRowIndexToModel(index);
        return index >= 0 && index < model.entries.size() ? model.entries.get(index) : null;
    }

    private void updateButtons() {
        boolean busy = active != null && !active.isProcessTerminated();
        usage.setRequired(busy || requesting || !model.entries.isEmpty());
        submit.setEnabled(!disposed && !busy && !requesting && selectedProfile() != null);
        stop.setEnabled(!disposed && busy);
        boolean selected = !disposed && !requesting && selectedJob() != null;
        refresh.setEnabled(selected);
        cancel.setEnabled(selected);
        read.setEnabled(selected);
    }

    private Path localDirectory() {
        String base = project.getBasePath();
        return base != null && Files.isDirectory(Path.of(base)) ? Path.of(base) : null;
    }

    private void requireTrusted() {
        if (disposed || project.isDisposed()) throw new IllegalStateException("The Slurm panel is closed.");
        if (!TrustedProjects.isProjectTrusted(project)) throw new IllegalStateException("Trust this project before contacting a scheduler.");
    }

    private void submit() {
        try {
            requireTrusted();
            if (active != null && !active.isProcessTerminated()) throw new IllegalStateException("Stop or finish the console run first.");
            if (requesting) throw new IllegalStateException("Wait for the current job request.");
            var host = selectedProfile();
            if (host == null) throw new IllegalArgumentException("Select a saved SSH host first.");
            var argv = ParametersListUtil.parse(command.getText(), false, false, true);
            if (argv.isEmpty() || argv.getFirst().isBlank()) throw new IllegalArgumentException("Enter an executable command.");
            int count;
            try { count = Integer.parseInt(cpus.getText().strip()); }
            catch (NumberFormatException invalid) { throw new IllegalArgumentException("CPUs per task must be a positive integer."); }
            var options = new SlurmOptions(name.getText(), partition.getText(), time.getText(), count, memory.getText(), logs.getText());
            String cwd = directory.getText().isBlank() ? host.workingDirectory() : directory.getText().strip();
            var plan = SlurmExecutionPlan.create(host, localDirectory(), cwd, argv,
                    new LinkedHashMap<>(environment.getEnvs()), environment.isPassParentEnvs(), options);
            var handler = SlurmProcessHandler.create(project, plan);
            active = handler;
            console.clear();
            console.attachToProcess(handler);
            handler.addProcessListener(new ProcessListener() {
                @Override public void processTerminated(ProcessEvent event) {
                    ApplicationManager.getApplication().invokeLater(() -> {
                        if (disposed || project.isDisposed() || active != handler) return;
                        boolean verified = handler.getUserData(SlurmProcessHandler.REMOTE_TERMINAL).getNow(false);
                        status.setText((verified ? "Finished Slurm job" : "Remote state unknown") + " (exit code " + event.getExitCode() + ").");
                        reloadJobs();
                    });
                }
            });
            status.setText("Submitting one batch job on " + host.name() + ".");
            updateButtons();
            handler.startNotify();
        } catch (Exception failure) { error("Submission", failure); }
    }

    private enum Operation {
        REFRESH("Refresh"), CANCEL("Cancel"), LOGS("Log read");
        final String label;
        Operation(String label) { this.label = label; }
    }

    private void jobAction(Operation operation) {
        try {
            requireTrusted();
            if (requesting) throw new IllegalStateException("Wait for the current job request.");
            var receipt = selectedJob();
            if (receipt == null) throw new IllegalArgumentException("Select a saved Slurm submission.");
            var local = localDirectory();
            requesting = true;
            status.setText(operation.label + " on the saved host " + receipt.profile().name() + ".");
            updateButtons();
            Thread.ofVirtual().name("KaryoForge saved Slurm request").start(() -> {
                String message;
                try {
                    output("Saved submission " + receipt.token() + " on " + receipt.profile().name() + "\n", false);
                    if (operation == Operation.LOGS) {
                        printLog("stdout", service.readLog(receipt, local, false), false);
                        printLog("stderr", service.readLog(receipt, local, true), true);
                        message = "Read the last 200 lines of each saved log.";
                    } else {
                        var result = operation == Operation.REFRESH ? service.refresh(receipt, local) : service.cancel(receipt, local);
                        message = "Job " + (result.jobId().isEmpty() ? result.token() : result.jobId()) + ": " + result.state()
                                + (result.exitCode() == null ? "" : " (exit code " + result.exitCode() + ")");
                        output(message + "\n", false);
                    }
                } catch (Exception failure) {
                    message = operation.label + " failed: " + RemoteRequestProcess.safe(failure.getMessage());
                    output(message + "\n", true);
                }
                String result = message;
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (disposed || project.isDisposed()) return;
                    requesting = false;
                    status.setText(result);
                    reloadJobs();
                });
            });
        } catch (Exception failure) { error(operation.label, failure); }
    }

    private void printLog(String title, RemoteRequestProcess.Output value, boolean error) {
        output(title + " (last 200 lines):\n" + value.text() + "\n", error);
        if (value.truncated()) output("Log preview was capped at 2 MiB; the full remote file is retained.\n", true);
    }

    private void output(String text, boolean error) {
        if (!disposed) console.print(text, error ? ConsoleViewContentType.ERROR_OUTPUT : ConsoleViewContentType.NORMAL_OUTPUT);
    }

    private void error(String operation, Exception failure) {
        String message = operation + " failed: " + RemoteRequestProcess.safe(failure.getMessage());
        status.setText(message);
        output(message + "\n", true);
        updateButtons();
    }

    private void stop() {
        var handler = active;
        if (handler != null && !handler.isProcessTerminated()) {
            status.setText("Cancelling the owned console submission; confirmation is pending.");
            handler.requestCancellation();
        }
    }

    SlurmProcessHandler activeProcess() { return active; }
    boolean requestBusy() { return requesting; }

    @Override public void dispose() {
        disposed = true;
        com.intellij.openapi.util.Disposer.dispose(usage);
        timer.stop();
        var handler = active;
        if (handler != null && !handler.isProcessTerminated()) handler.requestCancellation();
    }

    private static final class Jobs extends AbstractTableModel {
        private List<SlurmReceipt> entries = List.of();
        private static final String[] COLUMNS = {"Job", "Host", "Name", "State", "Exit", "Submission"};
        @Override public int getRowCount() { return entries.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int column) { return COLUMNS[column]; }
        @Override public Object getValueAt(int row, int column) {
            var receipt = entries.get(row);
            return switch (column) {
                case 0 -> receipt.jobId(); case 1 -> receipt.profile().toString(); case 2 -> receipt.name();
                case 3 -> receipt.state(); case 4 -> receipt.exitCode() == null ? "" : receipt.exitCode().toString();
                default -> receipt.token();
            };
        }
    }
}
