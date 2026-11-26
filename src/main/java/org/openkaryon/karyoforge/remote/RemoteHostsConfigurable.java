package org.openkaryon.karyoforge.remote;

import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.ui.ToolbarDecorator;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import org.jetbrains.annotations.NotNull;

import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.ListSelectionModel;
import java.awt.BorderLayout;
import java.util.Collections;
import java.util.List;

public final class RemoteHostsConfigurable implements SearchableConfigurable {
    private List<RemoteHostProfile> saved = List.of();
    private JBList<RemoteHostProfile> list;
    private DefaultListModel<RemoteHostProfile> model;

    @Override public @NotNull String getId() { return "org.openkaryon.karyoforge.remote.hosts"; }

    @Override public String getDisplayName() { return "Remote Hosts"; }

    @Override public JComponent createComponent() {
        model = new DefaultListModel<>();
        list = new JBList<>(model);
        list.getAccessibleContext().setAccessibleName("Saved remote hosts");
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        var renderer = new DefaultListCellRenderer();
        renderer.putClientProperty("html.disable", true);
        list.setCellRenderer(renderer);
        var controls = ToolbarDecorator.createDecorator(list).disableUpDownActions()
                .setAddAction(button -> edit(-1))
                .setEditAction(button -> edit(list.getSelectedIndex()))
                .setEditActionUpdater(event -> list.getSelectedIndex() >= 0)
                .setRemoveAction(button -> {
                    int index = list.getSelectedIndex();
                    if (index >= 0) model.remove(index);
                });
        var panel = new JPanel(new BorderLayout(0, 8));
        panel.add(new JBLabel("Save OpenSSH destinations and local trust file paths for use by other tools."), BorderLayout.NORTH);
        panel.add(controls.createPanel(), BorderLayout.CENTER);
        reset();
        return panel;
    }

    private void edit(int index) {
        var dialog = new RemoteHostDialog(list, index < 0 ? null : model.get(index));
        if (!dialog.showAndGet()) return;
        if (index >= 0) {
            model.set(index, dialog.profile());
        } else {
            int added = model.size();
            model.addElement(dialog.profile());
            list.setSelectedIndex(added);
        }
    }

    @Override public boolean isModified() { return model != null && !saved.equals(Collections.list(model.elements())); }

    @Override public void apply() throws ConfigurationException {
        if (!isModified()) return;
        var changes = Collections.list(model.elements());
        if (!RemoteHosts.getInstance().replace(saved, changes)) {
            throw new ConfigurationException("Remote Hosts changed in another settings window. Reload before applying.");
        }
        saved = List.copyOf(changes);
    }

    @Override public void reset() {
        if (model == null) return;
        saved = RemoteHosts.getInstance().profiles();
        model.clear();
        model.addAll(saved);
        if (!model.isEmpty()) list.setSelectedIndex(0);
    }

    @Override public void disposeUIResources() {
        saved = List.of();
        list = null;
        model = null;
    }
}
