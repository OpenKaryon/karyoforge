package org.openkaryon.karyoforge.database.ui;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;

import javax.swing.Action;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.ListSelectionModel;
import java.awt.BorderLayout;

import static org.openkaryon.karyoforge.database.ui.DatabaseSessionPanel.button;
import static org.openkaryon.karyoforge.database.ui.DatabaseSessionPanel.controls;

/** Text-only views with no execution or implicit fetch action. */
final class SqlInspectionDialog extends DialogWrapper {
    private final JPanel content = new JPanel(new BorderLayout());
    private final JBTextArea text = new JBTextArea();

    private SqlInspectionDialog(Project project, String title) {
        super(project, false);
        setTitle(title);
        setOKButtonText("Close");
        text.setEditable(false);
        text.getAccessibleContext().setAccessibleName(title);
        content.setPreferredSize(JBUI.size(700, 370));
    }

    static void value(Project project, FetchedGridModel.Selection selection) {
        var dialog = new SqlInspectionDialog(project, "Loaded Value");
        dialog.display(selection.description() + "\n\n" + selection.text());
        dialog.content.add(new JBScrollPane(dialog.text));
        dialog.init();
        dialog.show();
    }

    static void history(Project project, SqlQueryHistory history) {
        var dialog = new SqlInspectionDialog(project, "SQL History for This Tab");
        var list = new JBList<SqlQueryHistory.Entry>();
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.getAccessibleContext().setAccessibleName("SQL attempts");
        list.addListSelectionListener(event -> {
            var item = list.getSelectedValue();
            dialog.display(item == null ? "" : item.started() + "\n" + item + "\n\n" + item.sql());
        });
        Runnable refresh = () -> {
            var items = new DefaultListModel<SqlQueryHistory.Entry>();
            history.entries().forEach(items::addElement);
            list.setModel(items);
            if (items.isEmpty()) dialog.display("No retained attempts.");
            else list.setSelectedIndex(0);
        };
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JBScrollPane(list), new JBScrollPane(dialog.text));
        split.setDividerLocation(JBUI.scale(225));
        dialog.content.add(split);
        dialog.content.add(controls(button("Refresh", refresh), button("Clear History", () -> {
            history.clear();
            refresh.run();
        })), BorderLayout.SOUTH);
        refresh.run();
        dialog.init();
        dialog.show();
    }

    private void display(String value) {
        text.setText(value);
        text.setCaretPosition(0);
    }

    @Override protected JComponent createCenterPanel() { return content; }
    @Override protected Action[] createActions() { return new Action[]{getOKAction()}; }
}
