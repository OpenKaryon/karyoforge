package org.openkaryon.karyoforge.database.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.EditorNotificationProvider;
import com.intellij.ui.EditorNotifications;
import com.intellij.ui.components.JBLabel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import org.openkaryon.karyoforge.database.sql.DatabaseSqlFileType;
import org.openkaryon.karyoforge.usage.UsageCatalog;
import org.openkaryon.karyoforge.usage.UsageUi;

import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Dimension;
import java.util.function.Function;

import static org.openkaryon.karyoforge.database.ui.DatabaseSessionPanel.controls;

/** Displays the connection choice above the native SQL editor. */
public final class DatabaseConsoleSourceBar implements EditorNotificationProvider, DumbAware {
    @Override public @Nullable Function<? super @NotNull FileEditor, ? extends @Nullable JComponent>
            collectNotificationData(@NotNull Project project, @NotNull VirtualFile file) {
        if (!(file instanceof DatabaseConsoleFile) && (!file.isWritable()
                || file.getFileType() != DatabaseSqlFileType.INSTANCE
                || !UsageUi.visible(project, UsageCatalog.Capability.DATABASES, file))) return null;
        return editor -> project.isDisposed() ? null : create(project, file, editor);
    }

    static JComponent create(Project project, VirtualFile file, FileEditor editor) {
        var bridge = project.getService(DatabaseEditorBridge.class);
        String bound = bridge.sourceId(file);
        boolean console = file instanceof DatabaseConsoleFile;
        var profiles = ApplicationManager.getApplication().getService(DatabaseSources.class).profiles();
        var model = new DefaultComboBoxModel<Object>();
        String empty = bound != null && profiles.stream().noneMatch(p -> p.id().equals(bound))
                ? "Data source removed" : "Choose data source";
        if (!console) model.addElement(empty);
        profiles.forEach(model::addElement);
        var selector = new ComboBox<>(model);
        DatabaseSourcePresentation.configure(selector, profiles);
        selector.setSelectedItem(profiles.stream()
                .filter(profile -> profile.id().equals(bound)).map(Object.class::cast).findFirst().orElse(console ? null : empty));
        selector.setEnabled(!profiles.isEmpty() || (!console && bound != null));
        selector.getAccessibleContext().setAccessibleName(console ? "SQL console data source" : "SQL file data source");
        var label = new JBLabel("Data Source");
        label.setLabelFor(selector);
        var run = new JButton("Run statement");
        run.setToolTipText("Run the selection or current statement (Ctrl+Enter)");
        var explain = new JButton("Explain");
        explain.setToolTipText("Explain the selection or current statement");
        var access = new JBLabel();
        access.getAccessibleContext().setAccessibleName("SQL access mode");
        var details = new JLabel() {
            @Override public Dimension getMinimumSize() {
                return new Dimension(0, getPreferredSize().height);
            }

            @Override public Dimension getPreferredSize() {
                var size = super.getPreferredSize();
                int limit = com.intellij.util.ui.JBUI.scale(370);
                var parent = getParent();
                if (parent != null && parent.getWidth() > 0) {
                    var insets = parent.getInsets();
                    limit = Math.min(limit, Math.max(0, parent.getWidth() - insets.left - insets.right - 8));
                }
                return new Dimension(Math.min(size.width, limit), size.height);
            }
        };
        details.putClientProperty("html.disable", true);
        details.getAccessibleContext().setAccessibleName("SQL destination");
        Runnable refresh = () -> {
            var profile = selector.getSelectedItem() instanceof DatabaseSources.Profile selected ? selected : null;
            boolean available = editor instanceof TextEditor && profile != null;
            run.setEnabled(available);
            explain.setEnabled(available);
            access.setText(profile == null ? "" : profile.source().writable() ? "Read-write" : "Read-only");
            String text = profile == null ? (console ? empty : "") : DatabaseSourcePresentation.destination(profile.source());
            details.setText(text);
            details.setToolTipText(text);
            details.getAccessibleContext().setAccessibleDescription(text);
        };
        refresh.run();
        run.addActionListener(event -> execute(project, file, editor, selector, false));
        explain.addActionListener(event -> execute(project, file, editor, selector, true));
        selector.addActionListener(event -> {
            if (selector.getSelectedItem() instanceof DatabaseSources.Profile profile) {
                bridge.bindFile(file, profile.id());
            } else if (!console) {
                bridge.bindFile(file, null);
            }
            refresh.run();
        });
        return controls(label, selector, access, run, explain, details);
    }

    private static void execute(Project project, VirtualFile file, FileEditor editor, ComboBox<?> selector, boolean explain) {
        if (project.isDisposed() || !file.isValid() || !file.isWritable() || !(editor instanceof TextEditor text)
                || !text.isValid() || !(selector.getSelectedItem() instanceof DatabaseSources.Profile profile)) return;
        var bridge = project.getService(DatabaseEditorBridge.class);
        if (!profile.id().equals(bridge.sourceId(file))
                || ApplicationManager.getApplication().getService(DatabaseSources.class).profile(profile.id()) != profile) {
            EditorNotifications.getInstance(project).updateNotifications(file);
            return;
        }
        var nativeEditor = text.getEditor();
        if (nativeEditor.isDisposed()) return;
        var caret = nativeEditor.getCaretModel().getPrimaryCaret();
        bridge.run(file, nativeEditor.getDocument().getText(), caret.getSelectionStart(), caret.getSelectionEnd(), explain);
    }

    static void refreshOpenConsoles() {
        var sources = ApplicationManager.getApplication().getService(DatabaseSources.class);
        for (var project : ProjectManager.getInstance().getOpenProjects()) {
            if (project.isDisposed()) continue;
            var manager = FileEditorManager.getInstance(project);
            for (var file : manager.getOpenFiles()) {
                if (file instanceof DatabaseConsoleFile console) {
                    var profile = sources.profile(console.binding().sourceId());
                    if (profile != null && !profile.source().name().equals(console.binding().name())) {
                        console.bind(profile);
                        manager.updateFilePresentation(console);
                    }
                } else if (file.getFileType() != DatabaseSqlFileType.INSTANCE) {
                    continue;
                }
                EditorNotifications.getInstance(project).updateNotifications(file);
            }
        }
    }
}
