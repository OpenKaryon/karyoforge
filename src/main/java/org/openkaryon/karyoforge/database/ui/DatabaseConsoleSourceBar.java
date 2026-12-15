package org.openkaryon.karyoforge.database.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorManager;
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
import javax.swing.JComponent;
import java.util.function.Function;

import static org.openkaryon.karyoforge.database.ui.DatabaseSessionPanel.controls;
import static org.openkaryon.karyoforge.database.ui.DatabaseSessionPanel.literalListRenderer;

/** Displays the connection choice above the native SQL editor. */
public final class DatabaseConsoleSourceBar implements EditorNotificationProvider, DumbAware {
    @Override public @Nullable Function<? super @NotNull FileEditor, ? extends @Nullable JComponent>
            collectNotificationData(@NotNull Project project, @NotNull VirtualFile file) {
        if (!(file instanceof DatabaseConsoleFile) && (!file.isWritable()
                || file.getFileType() != DatabaseSqlFileType.INSTANCE
                || !UsageUi.visible(project, UsageCatalog.Capability.DATABASES, file))) return null;
        return editor -> project.isDisposed() ? null : create(project, file);
    }

    private static JComponent create(Project project, VirtualFile file) {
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
        selector.setRenderer(literalListRenderer());
        selector.setSelectedItem(profiles.stream()
                .filter(profile -> profile.id().equals(bound)).map(Object.class::cast).findFirst().orElse(console ? null : empty));
        selector.setEnabled(!profiles.isEmpty() || (!console && bound != null));
        selector.getAccessibleContext().setAccessibleName(console ? "SQL console data source" : "SQL file data source");
        var label = new JBLabel("Data Source");
        label.setLabelFor(selector);
        selector.addActionListener(event -> {
            if (selector.getSelectedItem() instanceof DatabaseSources.Profile profile) {
                bridge.bindFile(file, profile.id());
            } else if (!console) {
                bridge.bindFile(file, null);
            }
        });
        return controls(label, selector);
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
