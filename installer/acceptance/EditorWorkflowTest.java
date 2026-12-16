package org.openkaryon.karyoforge.qa;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorProvider;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.xmlb.XmlSerializer;
import org.openkaryon.karyoforge.database.ui.DatabaseSources;
import org.openkaryon.karyoforge.database.ui.SqlFileBindings;
import org.openkaryon.karyoforge.notebook.editor.NotebookFileEditor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** Use installed providers and persistence classes with a disposable project. */
public final class EditorWorkflowTest extends BasePlatformTestCase {
    public void testGitDashboardExpandsNestedLocalBranches() throws Exception {
        var root = new javax.swing.tree.DefaultMutableTreeNode("Branches");
        var local = new javax.swing.tree.DefaultMutableTreeNode("Local");
        var group = new javax.swing.tree.DefaultMutableTreeNode("feature");
        root.add(local);
        local.add(group);
        group.add(new javax.swing.tree.DefaultMutableTreeNode("test"));
        local.add(new javax.swing.tree.DefaultMutableTreeNode("main"));
        var tree = new javax.swing.JTree(root);
        tree.setRootVisible(false);
        var expand = Class.forName("git4idea.ui.branch.dashboard.FilteringBranchesTree")
                .getDeclaredMethod("karyoforgeExpandRows", javax.swing.JTree.class);
        expand.setAccessible(true);
        assertEquals(1, tree.getRowCount());
        expand.invoke(null, tree);
        assertEquals(4, tree.getRowCount());
        assertTrue(tree.isExpanded(0));
        assertTrue(tree.isExpanded(1));
    }

    public void testPackageDescriptionsWithoutChromium() throws Exception {
        String prefix = "com.jetbrains.python.packaging.toolwindow.details.";
        Class<?> panel = Class.forName(prefix + "PyPackagingJcefHtmlPanel");
        Class<?> controller = Class.forName(prefix + "PyPackageDescriptionController");
        assertEquals(panel, controller.getDeclaredField("htmlPanel").getType());
        Object view = panel.getConstructor(com.intellij.openapi.project.Project.class).newInstance(getProject());
        try {
            var scroll = (javax.swing.JScrollPane) panel.getMethod("getComponent").invoke(view);
            var text = (javax.swing.JTextArea) scroll.getViewport().getView();
            var update = panel.getMethod("setHtml", String.class);
            update.invoke(view, "<p>Example &amp; <strong>data</strong></p>");
            assertTrue(text.getText(), text.getText().contains("Example & data"));
            assertFalse(text.isEditable());
            update.invoke(view, "Another package");
            assertEquals("Another package", text.getText());
            assertEquals(0, text.getCaretPosition());
        } finally {
            Disposer.dispose((com.intellij.openapi.Disposable) view);
        }
    }

    public void testInternalTemplatesAreDiscoverableInBothRuntimeArchives() {
        var templates = com.intellij.ide.fileTemplates.FileTemplateManager.getInstance(getProject());
        assertEquals("py", templates.getInternalTemplate("Python Script").getExtension());
        assertEquals("pyi", templates.getInternalTemplate("Python Stub").getExtension());
        assertEquals("py", templates.getInternalTemplate("Python Unit Test").getExtension());
        assertEquals("py", templates.getInternalTemplate("Setup Script").getExtension());
        assertEquals("html", templates.getInternalTemplate("HTML File").getExtension());
        assertFalse(templates.getInternalTemplate("Python Unit Test").getText().isBlank());
        assertFalse(templates.getInternalTemplate("HTML File").getText().isBlank());
    }

    public void testNotebookSaveAndReopenPreservesMixedContent() throws Exception {
        String source = """
                {"nbformat":4,"nbformat_minor":5,"metadata":{"custom":"Ω"},"cells":[
                  {"id":"a","cell_type":"raw","metadata":{},"source":"keep"},
                  {"id":"b","cell_type":"code","metadata":{},"execution_count":1,"source":"print(42)",
                   "outputs":[{"output_type":"display_data","metadata":{},"data":{"text/html":"<b>42</b>"}}]}]}
                """;
        var file = myFixture.addFileToProject("analysis.ipynb", source).getVirtualFile();
        var provider = FileEditorProvider.EP_FILE_EDITOR_PROVIDER.getExtensionList().stream()
                .filter(p -> p.getEditorTypeId().equals("org.openkaryon.karyoforge.notebook")).findFirst().orElseThrow();
        var documents = FileDocumentManager.getInstance();
        var document = documents.getDocument(file);
        assertNotNull(document);
        String changed = source.replace("print(42)", "print(43)");
        for (int pass = 0; pass < 2; pass++) {
            assertEquals("JSON", file.getFileType().getName());
            assertTrue(provider.accept(getProject(), file));
            var editor = provider.createEditor(getProject(), file);
            try {
                assertTrue(editor instanceof NotebookFileEditor);
                assertSame(document, ((TextEditor) editor).getEditor().getDocument());
                assertEquals(pass == 0 ? source : changed, document.getText());
                if (pass == 0) {
                    WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText(changed));
                    documents.saveDocument(document);
                }
                assertEquals(changed, com.intellij.openapi.vfs.VfsUtilCore.loadText(file));
            } finally { Disposer.dispose(editor); }
        }
    }

    public void testPassiveSqlProfileAndLocalFileBinding() throws Exception {
        var file = myFixture.addFileToProject("review.sql", "SELECT 42;").getVirtualFile();
        assertEquals("KaryoForge SQL", file.getFileType().getName());
        var actions = ActionManager.getInstance();
        for (String id : new String[]{"database.runSql", "database.explainSql", "python.managePackages"})
            assertNotNull(actions.getAction("org.openkaryon.karyoforge." + id));
        Path home = Path.of(System.getProperty("java.io.tmpdir")).resolve(UUID.randomUUID().toString());
        var row = new DatabaseSources.Entry();
        row.id = UUID.randomUUID().toString();
        row.name = "Review";
        row.database = home.resolve("pending.db").toString();
        row.driver = home.resolve("absent.jar").toString();
        var snapshot = new DatabaseSources.Snapshot();
        snapshot.entries.add(row);
        var profiles = new DatabaseSources();
        profiles.loadState(XmlSerializer.deserialize(XmlSerializer.serialize(snapshot), DatabaseSources.Snapshot.class));
        assertEquals(row.id, profiles.getState().entries.getFirst().id);
        assertFalse(profiles.getState().entries.getFirst().writable);
        var state = new SqlFileBindings.Snapshot();
        String url = home.resolve("review.sql").toUri().toString();
        state.files.put(url, row.id);
        state.files.put("file:///invalid.sql", "invalid");
        var bindings = new SqlFileBindings();
        bindings.loadState(XmlSerializer.deserialize(XmlSerializer.serialize(state), SqlFileBindings.Snapshot.class));
        assertEquals(java.util.Map.of(url, row.id), bindings.getState().files);
        assertFalse(Files.exists(home));
    }
}
