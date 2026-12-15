package org.openkaryon.karyoforge.database.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.ui.EditorNotifications;
import org.openkaryon.karyoforge.database.core.DatabaseSource;
import org.openkaryon.karyoforge.database.core.JdbcSession.SchemaObject;
import org.openkaryon.karyoforge.database.core.TableDefinition;
import org.openkaryon.karyoforge.database.sql.LoadedDatabaseCatalog;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Routes editor execution through the same project command lane as the tool window. */
@Service(Service.Level.PROJECT)
public final class DatabaseEditorBridge {
    private final Project project;
    private record Catalog(DatabaseSource source, LoadedDatabaseCatalog data) {}
    private final ConcurrentHashMap<String, Catalog> catalogs = new ConcurrentHashMap<>();
    private final DatabaseSources sources = ApplicationManager.getApplication().getService(DatabaseSources.class);
    private VirtualFile selectedEditor;
    private DatabasesPanel panel;

    public DatabaseEditorBridge(Project project) { this.project = project; }

    public static boolean ownsFile(VirtualFile file) { return file instanceof DatabaseConsoleFile || file instanceof DatabaseTableFile; }

    void attach(DatabasesPanel owner) { panel = owner; }

    void detach(DatabasesPanel owner) {
        if (panel == owner) {
            panel = null;
            catalogs.clear();
        }
    }

    private SqlFileBindings bindings() { return project.getService(SqlFileBindings.class); }

    String sourceId(VirtualFile file) {
        if (file instanceof DatabaseConsoleFile console) return console.binding().sourceId();
        var binding = bindings().find(file);
        return binding == null ? null : binding.sourceId();
    }

    private Object choice(VirtualFile file) {
        return file instanceof DatabaseConsoleFile console ? console.binding() : bindings().find(file);
    }

    void bindFile(VirtualFile file, String sourceId) {
        if (file instanceof DatabaseConsoleFile console) {
            if (sourceId != null) rebindConsole(console, sourceId);
            return;
        }
        if (sourceId != null && sources.profile(sourceId) == null) return;
        if (java.util.Objects.equals(sourceId(file), sourceId)) return;
        bindings().bind(file, sourceId);
        if (panel != null) {
            panel.editorClosed(file);
            if (selectedEditor == file) panel.editorSelected(file);
        }
        EditorNotifications.getInstance(project).updateNotifications(file);
    }

    void publishCatalog(String sourceId, DatabaseSource connection,
                        List<SchemaObject> objects) {
        catalogs.put(sourceId, new Catalog(connection, new LoadedDatabaseCatalog(objects, Map.of())));
    }

    void publishDefinition(String sourceId, TableDefinition definition) {
        catalogs.computeIfPresent(sourceId, (id, catalog) ->
                new Catalog(catalog.source(), catalog.data().withDefinition(definition)));
    }

    void forgetCatalog(String sourceId) { catalogs.remove(sourceId); }

    public LoadedDatabaseCatalog catalogFor(VirtualFile file) {
        String source = sourceId(file);
        var profile = sources.profile(source);
        var catalog = source == null ? null : catalogs.get(source);
        return profile != null && catalog != null && profile.source().equals(catalog.source())
                ? catalog.data() : LoadedDatabaseCatalog.EMPTY;
    }

    DatabaseConsoleFile console(String sourceId, String sourceName, String text) {
        return new DatabaseConsoleFile(sourceId, sourceName, text);
    }

    private void rebindConsole(DatabaseConsoleFile console, String sourceId) {
        String previous = console.binding().sourceId();
        if (previous.equals(sourceId)) return;
        var profile = ApplicationManager.getApplication().getService(DatabaseSources.class).profile(sourceId);
        if (profile != null) {
            console.bind(profile);
            if (panel != null) panel.consoleSourceChanged(console, previous);
            FileEditorManager.getInstance(project).updateFilePresentation(console);
        }
        EditorNotifications.getInstance(project).updateNotifications(console);
    }

    VirtualFile selectedEditor() { return selectedEditor; }

    void editorSelected(VirtualFile file) {
        selectedEditor = file;
        if (panel != null) panel.editorSelected(file);
    }

    void editorClosed(VirtualFile file) {
        if (selectedEditor == file) editorSelected(null);
        if (panel != null) panel.editorClosed(file);
    }

    void editTable(String sourceId, SchemaObject object) {
        var window = ToolWindowManager.getInstance(project).getToolWindow(DatabasesToolWindowFactory.ID);
        if (window != null) { window.setAvailable(true); window.show(() -> {
            if (panel != null) panel.editTable(sourceId, object);
        }); }
    }

    public void run(VirtualFile editor, String text, int start, int end, boolean explain) {
        var window = ToolWindowManager.getInstance(project).getToolWindow(DatabasesToolWindowFactory.ID);
        if (window == null) return;
        window.setAvailable(true);
        window.show(pendingRun(editor, text, start, end, explain));
    }

    Runnable pendingRun(VirtualFile editor, String text, int start, int end, boolean explain) {
        var binding = choice(editor);
        var source = sourceId(editor);
        var profile = sources.profile(source);
        return () -> {
            if (project.isDisposed() || panel == null || !editor.isValid()
                    || !FileEditorManager.getInstance(project).isFileOpen(editor)) return;
            if (binding != choice(editor) || profile != sources.profile(source)) {
                panel.report("The SQL data source changed. Check the selection and run again.");
                return;
            }
            editorSelected(editor);
            panel.runFromEditor(source, editor, text, start, end, explain);
        };
    }
}
