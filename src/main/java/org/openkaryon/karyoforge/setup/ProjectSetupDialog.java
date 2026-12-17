package org.openkaryon.karyoforge.setup;

import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.components.*;
import com.intellij.ui.DocumentAdapter;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Literal native controls; closing the dialog discards its uncommitted draft. */
public final class ProjectSetupDialog extends DialogWrapper {
    private final Project project;
    private final ProjectAssessment.Result result;
    private final boolean initialOffer;
    final JBCheckBox offer = new JBCheckBox("Offer project setup when opening projects");
    final List<ChoiceRow> choices = new ArrayList<>();
    private JComponent content;
    private List<String> applied = List.of();
    record ChoiceRow(JBCheckBox selected, Supplier<ProjectSetupApplier.Choice> value) {}
    public ProjectSetupDialog(Project project, ProjectAssessment.Result result) {
        super(project); this.project = project; this.result = result;
        setTitle("Set Up Project - KaryoForge"); setOKButtonText("Apply Selected"); setCancelButtonText("Close");
        initialOffer = SetupPreferences.getInstance().offersOnOpen(); offer.setSelected(initialOffer); init();
    }
    public List<String> applied() { return applied; }
    @Override protected JComponent createCenterPanel() {
        if (content != null) return content;
        var rows = column();
        if (result.items().isEmpty()) rows.add(text("No supported project technologies were found in the inspected file names."));
        for (var item : result.items()) {
            var section = column(); section.add(text(item.kind() + " - " + item.evidence().files() + " files: " + String.join(", ", item.evidence().examples()), "Project setup evidence " + item.kind()));
            section.add(text(item.status(), "Project setup status " + item.kind()));
            if (item.kind() == ProjectKind.PYTHON && !item.modules().isEmpty()) python(item, section);
            else if (SetupLanguageSupport.current() != null && item.state() != ProjectAssessment.State.READY) {
                if (item.kind() == ProjectKind.NEXTFLOW) nextflow(item, section);
                else if (item.kind().pack() != null) server(item, section);
            }
            if (item.kind().pack() != null || item.kind() == ProjectKind.NEXTFLOW) {
                var settings = new JButton(SetupLanguageSupport.current() == null ? "Open Plugins..." : "Open Language Settings...");
                settings.addActionListener(unused -> {
                    if (SetupLanguageSupport.current() == null) ShowSettingsUtil.getInstance().showSettingsDialog(project, "Plugins");
                    else SetupLanguageSupport.current().showSettings(project, item.kind() == ProjectKind.NEXTFLOW);
                });
                section.add(settings);
            }
            for (var run : item.runs()) {
                var selected = check("Create run configuration '" + run.name() + "': " + run.commandLine(), true);
                section.add(selected); choices.add(new ChoiceRow(selected, () -> new ProjectSetupApplier.RunChoice(run.name(), run.executable(), run.arguments())));
            }
            section.setBorder(JBUI.Borders.emptyBottom(12)); rows.add(section);
        }
        if (result.scan().limited()) rows.add(text("Only part of this project was inspected because a scan limit was reached; additional technologies may be missing."));
        var panel = new JPanel(new BorderLayout(0, 8));
        panel.add(text("Checked items are applied only with Apply Selected. Nothing is installed or downloaded. Explicit assessment checks Python versions and kernel packages. Language-server choices affect application settings; interpreter choices affect the selected modules."), BorderLayout.NORTH);
        var scroll = new JBScrollPane(rows); scroll.setMinimumSize(new Dimension(JBUI.scale(480), JBUI.scale(160)));
        panel.add(scroll, BorderLayout.CENTER); panel.add(offer, BorderLayout.SOUTH);
        panel.setPreferredSize(new Dimension(JBUI.scale(780), JBUI.scale(530)));
        content = panel;
        return panel;
    }
    private void python(ProjectAssessment.Item item, JPanel section) {
        var selected = check("Configure Python", !item.interpreters().isEmpty()); section.add(selected);
        var candidates = new java.util.LinkedHashMap<String, SetupPython.Candidate>();
        for (var candidate : item.interpreters()) candidates.putIfAbsent(candidate.executable().toString(), candidate);
        // The editable value must remain a path, even after editing a discovered interpreter.
        var picker = new JComboBox<>(candidates.keySet().toArray(String[]::new));
        picker.setPrototypeDisplayValue("m".repeat(34));
        picker.setEditable(true);
        picker.getAccessibleContext().setAccessibleName("Setup Python interpreter");
        var editor = (JTextComponent) picker.getEditor().getEditorComponent();
        editor.getAccessibleContext().setAccessibleName("Setup Python executable");
        var info = new JBLabel();
        info.putClientProperty("html.disable", true);
        info.getAccessibleContext().setAccessibleName("Setup Python details");
        Runnable refresh = () -> {
            String path = editor.getText();
            var candidate = candidates.get(path);
            info.setText(path.isBlank() ? "Choose an executable." : candidate == null
                    ? "Custom path · Not checked" : details(candidate));
        };
        editor.getDocument().addDocumentListener(new DocumentAdapter() {
            @Override protected void textChanged(DocumentEvent event) { refresh.run(); }
        });
        refresh.run();
        var browse = new JButton("Browse Python..."); browse.addActionListener(unused -> choose("Choose Python Executable", file -> {
            picker.setSelectedItem(file.toString()); selected.setSelected(true);
        }));
        var line = new JPanel(new BorderLayout(JBUI.scale(6), 0));
        line.setAlignmentX(Component.LEFT_ALIGNMENT);
        line.add(picker, BorderLayout.CENTER);
        line.add(browse, BorderLayout.EAST);
        section.add(line);
        section.add(info);
        var modules = item.modules();
        var moduleChecks = new ArrayList<JBCheckBox>();
        var count = new JBLabel();
        count.getAccessibleContext().setAccessibleName("Setup Python module count");
        var all = new JButton("Select all");
        var none = new JButton("Clear selection");
        if (modules.size() > 1) section.add(row(count, all, none));
        Runnable update = () -> {
            long total = moduleChecks.stream().filter(AbstractButton::isSelected).count();
            count.setText(total + " of " + modules.size() + " modules selected");
            all.setEnabled(selected.isSelected() && total < modules.size());
            none.setEnabled(selected.isSelected() && total > 0);
        };
        for (var module : modules) {
            String title = "Use Python for module " + module.module().getName();
            String sdk = module.sdkName() == null ? "No SDK" : module.sdkName();
            var box = check(title + " · " + (module.inherited() ? "Inherited: " : "") + sdk, true);
            box.getAccessibleContext().setAccessibleName(title);
            box.setEnabled(selected.isSelected());
            box.addActionListener(event -> update.run());
            section.add(box);
            moduleChecks.add(box);
        }
        all.addActionListener(event -> { moduleChecks.forEach(box -> box.setSelected(true)); update.run(); });
        none.addActionListener(event -> { moduleChecks.forEach(box -> box.setSelected(false)); update.run(); });
        selected.addItemListener(event -> {
            moduleChecks.forEach(box -> box.setEnabled(selected.isSelected()));
            update.run();
        });
        update.run();
        choices.add(new ChoiceRow(selected, () -> {
            if (editor.getText().isBlank()) throw new IllegalArgumentException("Choose a Python interpreter or uncheck Configure Python.");
            Path executable = Path.of(editor.getText());
            var chosen = new ArrayList<ProjectAssessment.ModuleState>();
            for (int i = 0; i < modules.size(); i++) if (moduleChecks.get(i).isSelected()) chosen.add(modules.get(i));
            return new ProjectSetupApplier.PythonChoice(executable, chosen);
        }));
    }
    private static String details(SetupPython.Candidate candidate) {
        String origin = switch (candidate.source()) {
            case PROJECT_ENVIRONMENT -> "Project environment";
            case CONFIGURED -> "Configured SDK";
            case PATH -> "PATH";
            case LAUNCHER -> "Python launcher";
        };
        var probe = candidate.probe();
        if (probe == null) return origin + " · Version and kernel unverified";
        return "Python " + probe.version() + " · " + origin + (probe.jupyterReady()
                ? " · Jupyter kernel ready" : " · Jupyter kernel dependencies missing");
    }
    private void server(ProjectAssessment.Item item, JPanel section) {
        if (!ProjectAssessment.SERVERS.containsKey(item.kind().pack()) && item.executables().isEmpty()) return;
        var selected = check("Configure " + item.kind() + " language server", !item.executables().isEmpty()); section.add(selected);
        var picker = new JComboBox<>(item.executables().toArray(Path[]::new)); picker.getAccessibleContext().setAccessibleName("Setup " + item.kind() + " server");
        var browse = new JButton("Browse " + item.kind() + " Server..."); browse.addActionListener(unused -> choose("Choose Installed Language Server", file -> { picker.addItem(file); picker.setSelectedItem(file); selected.setSelected(true); }));
        section.add(row(picker, browse)); section.add(text("Arguments: " + String.join(" ", item.arguments())));
        choices.add(new ChoiceRow(selected, () -> {
            Path path = (Path) picker.getSelectedItem(); if (path == null) throw new IllegalArgumentException("Choose a server or uncheck " + item.kind() + ".");
            return new ProjectSetupApplier.ServerChoice(item.kind().pack(), path, item.arguments(), item.profile());
        }));
    }
    private void nextflow(ProjectAssessment.Item item, JPanel section) {
        var selected = check("Configure Nextflow language server", false); section.add(selected);
        var java = new JComboBox<>(item.javas().toArray(Path[]::new)); java.getAccessibleContext().setAccessibleName("Setup Nextflow Java");
        var jar = new JBTextField(35); jar.getAccessibleContext().setAccessibleName("Setup Nextflow JAR");
        var browse = new JButton("Browse Nextflow JAR..."); browse.addActionListener(unused -> choose("Choose Nextflow Language Server JAR", file -> { jar.setText(file.toString()); selected.setSelected(true); }));
        section.add(row(new JLabel("Java"), java)); section.add(row(new JLabel("Server JAR"), jar, browse));
        choices.add(new ChoiceRow(selected, () -> {
            Path runtime = (Path) java.getSelectedItem();
            if (runtime == null || jar.getText().isBlank()) throw new IllegalArgumentException("Choose Java and a Nextflow server JAR or uncheck Nextflow.");
            return new ProjectSetupApplier.NextflowChoice(runtime, Path.of(jar.getText().strip()), item.nextflowCommand());
        }));
    }
    private void choose(String title, java.util.function.Consumer<Path> selected) {
        FileChooser.chooseFile(FileChooserDescriptorFactory.singleFile().withTitle(title), project, null, file -> { if (file.isInLocalFileSystem()) selected.accept(file.toNioPath()); });
    }
    List<ProjectSetupApplier.Choice> selectedChoices() {
        var selected = new ArrayList<ProjectSetupApplier.Choice>(); for (var row : choices) if (row.selected().isSelected()) selected.add(row.value().get()); return List.copyOf(selected);
    }
    @Override protected @Nullable ValidationInfo doValidate() {
        try { ProjectSetupApplier.validate(project, selectedChoices()); return null; }
        catch (IllegalArgumentException invalid) { return new ValidationInfo(invalid.getMessage()); }
    }
    @Override protected void doOKAction() {
        try { applied = ProjectSetupApplier.apply(project, selectedChoices()); }
        catch (IllegalArgumentException | IllegalStateException failure) { setErrorText(failure.getMessage()); return; }
        if (offer.isSelected() != initialOffer) SetupPreferences.getInstance().setOfferOnOpen(offer.isSelected()); super.doOKAction();
    }
    private static JBCheckBox check(String title, boolean selected) { var box = new JBCheckBox(title, selected); box.putClientProperty("html.disable", Boolean.TRUE); return box; }
    private static JPanel column() {
        var panel = new JPanel() { @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); } };
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS)); panel.setAlignmentX(Component.LEFT_ALIGNMENT); return panel;
    }
    private static JPanel row(JComponent... components) { var panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0)); for (var component : components) panel.add(component); panel.setAlignmentX(Component.LEFT_ALIGNMENT); return panel; }
    private static JComponent text(String value) {
        return text(value, "Project setup information");
    }
    private static JComponent text(String value, String accessibleName) {
        var text = new JTextArea(value); text.getAccessibleContext().setAccessibleName(accessibleName); text.setEditable(false); text.setOpaque(false); text.setLineWrap(true); text.setWrapStyleWord(true); text.setFont(UIManager.getFont("Label.font")); text.setColumns(72); text.setMinimumSize(new Dimension(0, text.getFontMetrics(text.getFont()).getHeight())); text.setAlignmentX(Component.LEFT_ALIGNMENT); return text;
    }
}
