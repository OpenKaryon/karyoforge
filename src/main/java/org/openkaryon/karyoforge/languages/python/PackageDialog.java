package org.openkaryon.karyoforge.languages.python;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;

import javax.swing.*;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

final class PackageDialog extends DialogWrapper {
    record Entry(String name, String version) {
        @Override public String toString() { return name + "    " + version; }
    }

    record Change(boolean install, String name) {
        private static final String NAME = "[a-zA-Z0-9](?:[a-zA-Z0-9._-]*[a-zA-Z0-9])?";
        private static final Pattern PACKAGE = Pattern.compile(NAME);
        private static final Pattern SPEC = Pattern.compile(NAME + "(?:==[a-zA-Z0-9][a-zA-Z0-9._+!-]*)?");

        Change {
            if (!(install ? SPEC : PACKAGE).matcher(name).matches()) {
                throw new IllegalArgumentException(install ? "Enter a package name or name==version."
                        : "Select an installed package.");
            }
        }

        List<String> arguments() {
            return install ? List.of("install", "--no-user", name) : List.of("uninstall", "--yes", name);
        }
    }

    private final JBList<Entry> installed;
    private final JBTextField spec = new JBTextField();
    private final JRadioButton add = new JRadioButton("Install by name or name==version", true);
    private final JRadioButton remove = new JRadioButton("Uninstall selected package");
    private final Path python;

    PackageDialog(Project project, String module, Path python, List<Entry> entries) {
        super(project, false);
        this.python = python;
        installed = new JBList<>(entries.toArray(Entry[]::new));
        installed.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        installed.setVisibleRowCount(12);
        var mode = new ButtonGroup();
        mode.add(add);
        mode.add(remove);
        add.addItemListener(event -> spec.setEnabled(add.isSelected()));
        setTitle("Python Packages — " + module);
        setOKButtonText("Review Changes");
        setCancelButtonText("Close");
        init();
    }

    Change change() {
        var entry = installed.getSelectedValue();
        return new Change(add.isSelected(), add.isSelected() ? spec.getText().strip() : entry == null ? "" : entry.name());
    }

    @Override protected ValidationInfo doValidate() {
        try { change(); return null; }
        catch (IllegalArgumentException error) {
            return new ValidationInfo(error.getMessage(), add.isSelected() ? spec : installed);
        }
    }

    @Override protected JComponent createCenterPanel() {
        var scroll = new JBScrollPane(installed);
        scroll.setPreferredSize(JBUI.size(480, 250));
        var interpreter = new JBTextField(python.toString());
        interpreter.setEditable(false);
        interpreter.setColumns(40);
        return FormBuilder.createFormBuilder().addLabeledComponent("Interpreter", interpreter)
                .addComponent(new JLabel("Installed packages (" + installed.getModel().getSize() + ")"))
                .addComponent(scroll).addComponent(remove).addComponent(add).addComponent(spec).getPanel();
    }
}
