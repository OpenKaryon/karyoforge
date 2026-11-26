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

import javax.swing.DefaultComboBoxModel;
import javax.swing.JComponent;
import java.util.function.Function;

import static org.openkaryon.karyoforge.database.ui.DatabaseSessionPanel.controls;
import static org.openkaryon.karyoforge.database.ui.DatabaseSessionPanel.literalListRenderer;

/** Displays the connection choice above the native SQL editor. */
public final class DatabaseConsoleSourceBar implements EditorNotificationProvider, DumbAware {
    @Override public @Nullable Function<? super @NotNull FileEditor, ? extends @Nullable JComponent>
            collectNotificationData(@NotNull Project project, @NotNull VirtualFile file) {
        if (!(file instanceof DatabaseConsoleFile console)) return null;
        return editor -> project.isDisposed() ? null : create(project, console);
    }

    private static JComponent create(Project project, DatabaseConsoleFile console) {
        var profiles = ApplicationManager.getApplication().getService(DatabaseSources.class).profiles();
        var selector = new ComboBox<>(new DefaultComboBoxModel<>(profiles.toArray(DatabaseSources.Profile[]::new)));
        selector.setRenderer(literalListRenderer());
        selector.setSelectedItem(profiles.stream()
                .filter(profile -> profile.id().equals(console.binding().sourceId())).findFirst().orElse(null));
        selector.setEnabled(!profiles.isEmpty());
        selector.getAccessibleContext().setAccessibleName("SQL console data source");
        var label = new JBLabel("Data Source");
        label.setLabelFor(selector);
        selector.addActionListener(event -> {
            if (selector.getSelectedItem() instanceof DatabaseSources.Profile profile) {
                project.getService(DatabaseEditorBridge.class).rebindConsole(console, profile.id());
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
                    EditorNotifications.getInstance(project).updateNotifications(console);
                }
            }
        }
    }
}
