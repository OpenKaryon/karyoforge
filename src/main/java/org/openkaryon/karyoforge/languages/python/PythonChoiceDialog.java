package org.openkaryon.karyoforge.languages.python;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;

import javax.swing.JComponent;

/** A module/environment choice with an explicit Apply and a side-effect-free Cancel. */
final class PythonChoiceDialog extends DialogWrapper {
    private final ComboBox<String> choices;
    private final String message;

    private PythonChoiceDialog(Project project, String title, String message, String[] labels, int initial) {
        super(project, false);
        this.message = message;
        choices = selector(labels, initial);
        setTitle(title);
        setOKButtonText("Select");
        init();
    }

    static int choose(Project project, String title, String message, String[] labels) {
        return choose(project, title, message, labels, 0);
    }

    static ComboBox<String> selector(String[] labels, int initial) {
        String[] plain = labels.clone();
        for (int i = 0; i < plain.length; i++) {
            // Module names may otherwise be interpreted as HTML by Swing.
            if (plain[i].regionMatches(true, 0, "<html>", 0, 6)) plain[i] = " " + plain[i];
        }
        var box = new ComboBox<>(plain);
        box.setMinimumAndPreferredWidth(JBUI.scale(460));
        box.setSelectedIndex(initial);
        box.setToolTipText(plain[initial]);
        box.addActionListener(event -> box.setToolTipText((String) box.getSelectedItem()));
        return box;
    }

    static int choose(Project project, String title, String message, String[] labels, int initial) {
        if (labels.length == 0) return -1;
        var dialog = new PythonChoiceDialog(project, title, message, labels, initial);
        return dialog.showAndGet() ? dialog.choices.getSelectedIndex() : -1;
    }

    @Override protected @NotNull JComponent createCenterPanel() {
        var prompt = new JBLabel(message);
        prompt.setToolTipText(message);
        var size = prompt.getPreferredSize();
        size.width = Math.min(size.width, choices.getPreferredSize().width);
        prompt.setPreferredSize(size);
        return FormBuilder.createFormBuilder().addComponent(prompt).addComponent(choices).getPanel();
    }

    @Override public JComponent getPreferredFocusedComponent() { return choices; }
}
