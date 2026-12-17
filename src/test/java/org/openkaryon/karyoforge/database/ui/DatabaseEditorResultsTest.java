package org.openkaryon.karyoforge.database.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.UIUtil;
import org.openkaryon.karyoforge.database.core.DatabaseTimeouts;
import org.openkaryon.karyoforge.database.core.JdbcSession.SchemaObject;
import org.openkaryon.karyoforge.database.core.ResultLimits;
import org.openkaryon.karyoforge.database.core.SqliteSource;
import org.openkaryon.karyoforge.database.driver.DriverLease;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JTable;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

public final class DatabaseEditorResultsTest extends BasePlatformTestCase {
    @Override protected com.intellij.testFramework.fixtures.TempDirTestFixture createTempDirTestFixture() {
        return new com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl();
    }

    public void testEditorsKeepDetachedResultsAndOnlyTheOriginalEditorCanPage() throws Exception {
        var database = Files.createTempFile("karyoforge-editor-results-", ".sqlite");
        var driver = Path.of(System.getProperty("karyoforge.database.sqlite.driver"));
        try (var lease = DriverLease.open(driver, "org.sqlite.JDBC");
             var connection = lease.driver().connect("jdbc:sqlite:" + database, new Properties());
             var statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE samples (id INTEGER PRIMARY KEY)");
            statement.executeUpdate("INSERT INTO samples VALUES (10),(20),(30)");
        }
        var sources = new DatabaseSources();
        String id = sources.save(null, new SqliteSource("Owned SQLite", database, driver));
        sources.saveLimits(id, new ResultLimits(2, 6, 8192, 128, 8, 16),
                DatabaseTimeouts.DEFAULT);
        var bridge = getProject().getService(DatabaseEditorBridge.class);
        var workspace = new DatabaseSessionPanel(getProject(), sources.profiles().getFirst(), bridge, () -> {});
        try {
            find(workspace.actionButtons(), JButton.class, button -> button.getText().equals("Connect")).doClick();
            await(workspace::connected);
            var table = find(workspace, JTable.class, grid -> "Database query results".equals(grid.getAccessibleContext().getAccessibleName()));
            var next = find(workspace, JButton.class, button -> button.getText().equals("Next Result Page"));
            var first = bridge.console(id, "First", "");
            var second = bridge.console(id, "Second", "");
            String query = "SELECT id FROM samples ORDER BY id";
            workspace.runFromEditor(first, query, 0, 0, false);
            await(() -> !workspace.busy() && next.isEnabled());
            assertEquals("10", table.getValueAt(0, 0));
            table.changeSelection(0, 0, false, false);
            assertEquals("10", FetchedGridModel.selected(table).text());
            assertTrue(find(workspace, JButton.class, button -> "View Value".equals(button.getText())).isEnabled());
            assertTrue(next.isEnabled());

            workspace.selectEditorResult(second);
            assertFalse(next.isEnabled());
            assertEquals(0, table.getRowCount());
            workspace.selectEditorResult(first);
            assertTrue(next.isEnabled());
            assertEquals("10", table.getValueAt(0, 0));
            next.doClick();
            await(() -> !workspace.busy() && table.getRowCount() == 1);
            assertEquals("30", table.getValueAt(0, 0));

            workspace.runFromEditor(first, "SELECT * FROM missing_table", 0, 0, false);
            await(() -> !workspace.busy());
            assertEquals("30", table.getValueAt(0, 0));
            assertFalse(next.isEnabled());

            workspace.runFromEditor(second, query, 0, 0, false);
            await(() -> !workspace.busy() && next.isEnabled());
            workspace.selectEditorResult(first);
            assertFalse(next.isEnabled());
            assertEquals("30", table.getValueAt(0, 0));
            workspace.selectEditorResult(second);
            assertTrue(next.isEnabled());

            var provider = new DatabaseTableEditorProvider();
            var tableFile = new DatabaseTableFile(workspace, new SchemaObject("samples", "table"));
            assertTrue(provider.accept(getProject(), tableFile));
            var browser = (DatabaseTableEditor) provider.createEditor(getProject(), tableFile);
            try {
                browser.selectNotify();
                await(() -> !workspace.busy() && browser.hasNext());
                var grid = find(browser.getComponent(), JTable.class,
                        item -> "Table editor rows".equals(item.getAccessibleContext().getAccessibleName()));
                assertEquals("10", grid.getValueAt(0, 0));
                assertFalse(next.isEnabled());
                find(browser.getComponent(), JButton.class, button -> button.getText().equals("Next Page")).doClick();
                await(() -> !workspace.busy() && grid.getRowCount() == 1);
                assertEquals("30", grid.getValueAt(0, 0));
            } finally {
                browser.dispose();
            }

            find(workspace.actionButtons(), JButton.class, button -> button.getText().equals("Disconnect")).doClick();
            await(() -> !workspace.connected());
        } finally {
            workspace.dispose();
            bridge.forgetCatalog(id);
            Files.deleteIfExists(database);
        }
    }

    public void testSourceSelectorPreservesTheDocumentAndKeepsSessionResultsIsolated() throws Exception {
        var driver = Path.of(System.getProperty("karyoforge.database.sqlite.driver"));
        var firstDatabase = fixture(driver, "first_catalog", 10);
        var secondDatabase = fixture(driver, "second_catalog", 40);
        var sources = ApplicationManager.getApplication().getService(DatabaseSources.class);
        var previous = sources.getState();
        sources.loadState(new DatabaseSources.Snapshot());
        var first = sources.save(null, new SqliteSource("First database", firstDatabase, driver));
        var second = sources.save(null, new SqliteSource("Second database", secondDatabase, driver));
        sources.saveLimits(first, new ResultLimits(2, 6, 8192, 128, 8, 16), DatabaseTimeouts.DEFAULT);
        var bridge = getProject().getService(DatabaseEditorBridge.class);
        var panel = new DatabasesPanel(getProject());
        var editorManager = FileEditorManager.getInstance(getProject());
        var query = "SELECT id FROM samples ORDER BY id";
        var retained = bridge.console(first, "First database", query);
        var switched = bridge.console(first, "First database", query);
        try {
            bridge.editorSelected(retained);
            connect(panel);
            panel.runFromEditor(first, retained, query, 0, 0, false);
            await(() -> nextPage(panel).isEnabled());
            assertEquals("10", results(panel).getValueAt(0, 0));

            bridge.editorSelected(switched);
            assertTrue(bridge.catalogFor(switched).objects().stream().anyMatch(object -> object.name().equals("first_catalog")));
            panel.runFromEditor(first, switched, query, 0, 0, false);
            await(() -> nextPage(panel).isEnabled());
            assertEquals("10", results(panel).getValueAt(0, 0));

            var opened = editorManager.openFile(switched, true);
            assertEquals(1, opened.length);
            var document = FileDocumentManager.getInstance().getDocument(switched);
            assertNotNull(document);
            var provider = new DatabaseConsoleSourceBar();
            var header = provider.collectNotificationData(getProject(), switched).apply(opened[0]);
            var selector = find(header, JComboBox.class, item -> true);
            assertEquals(first, ((DatabaseSources.Profile) selector.getSelectedItem()).id());
            var destination = find(header, JLabel.class,
                    item -> "SQL destination".equals(item.getAccessibleContext().getAccessibleName()));
            assertTrue(destination.getText(), destination.getText().contains(firstDatabase.toString()));
            assertTrue(find(header, JButton.class, item -> item.getText().equals("Run statement")).isEnabled());
            assertTrue(find(header, JButton.class, item -> item.getText().equals("Explain")).isEnabled());
            var previousStatus = find(panel, JLabel.class,
                    item -> "Database status".equals(item.getAccessibleContext().getAccessibleName()));
            selector.setSelectedItem(sources.profiles().getLast());
            assertTrue(destination.getText(), destination.getText().contains(secondDatabase.toString()));
            await(() -> previousStatus.getText().startsWith("Stopped paging."));

            assertEquals(second, switched.binding().sourceId());
            assertEquals("Second database Console.sql", switched.getPresentableName());
            assertSame(document, FileDocumentManager.getInstance().getDocument(switched));
            assertEquals(query, document.getText());
            assertEquals(0, results(panel).getRowCount());
            assertFalse(nextPage(panel).isEnabled());
            assertFalse(button(panel, "Disconnect").isEnabled());

            connect(panel);
            var names = bridge.catalogFor(switched).objects().stream().map(SchemaObject::name).toList();
            assertTrue(names.contains("second_catalog"));
            assertFalse(names.contains("first_catalog"));
            panel.runFromEditor(second, switched, query, 0, 0, false);
            await(() -> results(panel).getRowCount() == 3);
            assertEquals("40", results(panel).getValueAt(0, 0));

            bridge.editorSelected(retained);
            assertEquals("10", results(panel).getValueAt(0, 0));
            assertFalse(nextPage(panel).isEnabled());
            disconnect(panel);

            bridge.editorSelected(switched);
            assertEquals("40", results(panel).getValueAt(0, 0));
            disconnect(panel);
        } finally {
            editorManager.closeFile(switched);
            panel.dispose();
            sources.loadState(previous);
            bridge.forgetCatalog(first);
            bridge.forgetCatalog(second);
            Files.deleteIfExists(firstDatabase);
            Files.deleteIfExists(secondDatabase);
        }
    }

    public void testOrdinarySqlFilesKeepIndependentSourcesAndNeverFollowPanelSelection() throws Exception {
        var driver = Path.of(System.getProperty("karyoforge.database.sqlite.driver"));
        var firstDatabase = fixture(driver, "first_catalog", 10);
        var secondDatabase = fixture(driver, "second_catalog", 40);
        var sources = ApplicationManager.getApplication().getService(DatabaseSources.class);
        var previous = sources.getState();
        sources.loadState(new DatabaseSources.Snapshot());
        var first = sources.save(null, new SqliteSource("First", firstDatabase, driver));
        var second = sources.save(null, new SqliteSource("Second", secondDatabase, driver));
        var bridge = getProject().getService(DatabaseEditorBridge.class);
        var panel = new DatabasesPanel(getProject());
        var manager = FileEditorManager.getInstance(getProject());
        var query = "SELECT id FROM samples ORDER BY id";
        var a = myFixture.addFileToProject("a.sql", query).getVirtualFile();
        var b = myFixture.addFileToProject("b.sql", query).getVirtualFile();
        try {
            var opened = manager.openFile(a, true);
            manager.openFile(b, true);
            var header = DatabaseConsoleSourceBar.create(getProject(), a, opened[0]);
            var run = find(header, JButton.class, item -> item.getText().equals("Run statement"));
            var mode = find(header, JLabel.class, item -> "SQL access mode".equals(item.getAccessibleContext().getAccessibleName()));
            assertFalse(run.isEnabled());
            var selector = find(header, JComboBox.class, item -> true);
            selector.setSelectedItem(sources.profile(first));
            assertTrue(run.isEnabled());
            assertEquals("Read-only", mode.getText());
            var destination = find(header, JLabel.class,
                    item -> "SQL destination".equals(item.getAccessibleContext().getAccessibleName()));
            assertTrue(destination.getToolTipText().contains(firstDatabase.toString()));
            for (int width : new int[]{460, 1100}) {
                header.setSize(width, 300);
                header.doLayout();
                assertTrue(destination.getX() + destination.getWidth() <= width);
                org.openkaryon.karyoforge.NativePanelEvidence.capture(header, "sql", width);
            }
            bridge.bindFile(b, second);
            bridge.editorSelected(a);
            connect(panel);
            bridge.editorSelected(b);
            connect(panel);
            assertEquals(first, bridge.sourceId(a));
            assertEquals(second, bridge.sourceId(b));
            assertTrue(bridge.catalogFor(a).objects().stream().anyMatch(o -> o.name().equals("first_catalog")));
            assertTrue(bridge.catalogFor(b).objects().stream().noneMatch(o -> o.name().equals("first_catalog")));
            bridge.pendingRun(a, query, 0, 0, false).run();
            await(() -> results(panel).getRowCount() == 3);
            assertEquals("10", results(panel).getValueAt(0, 0));
            bridge.pendingRun(b, query, 0, 0, false).run();
            await(() -> results(panel).getRowCount() == 3);
            assertEquals("40", results(panel).getValueAt(0, 0));

            var queued = bridge.pendingRun(a, "SELECT 99", 0, 0, true);
            bridge.bindFile(a, second);
            bridge.bindFile(a, first);
            queued.run();
            assertEquals("The SQL data source changed. Check the selection and run again.", status(panel));
            var bindings = getProject().getService(SqlFileBindings.class);
            var stored = bindings.getState();
            assertEquals(first, stored.files.get(a.getUrl()));
            assertEquals(second, stored.files.get(b.getUrl()));
            manager.closeFile(a);
            bindings.loadState(new SqlFileBindings.Snapshot());
            assertNull(bridge.sourceId(a));
            bindings.loadState(stored);
            manager.openFile(a, true);
            assertEquals(first, bridge.sourceId(a));
            bridge.bindFile(a, null);
            assertTrue(bridge.catalogFor(a).objects().isEmpty());
            bridge.pendingRun(a, query, 0, 0, false).run();
            assertTrue(status(panel).contains("Choose a data source"));
            bridge.bindFile(a, first);
            bridge.editorSelected(a);
            var stale = bridge.pendingRun(a, query, 0, 0, false);
            sources.save(first, new SqliteSource("Moved", secondDatabase, driver));
            stale.run();
            assertTrue(status(panel).contains("changed"));
            assertTrue(bridge.catalogFor(a).objects().isEmpty());
            bridge.pendingRun(a, query, 0, 0, false).run();
            assertTrue(status(panel).contains("Reconnect"));
            disconnect(panel);
            bridge.editorSelected(b);
            sources.remove(first);
            bridge.pendingRun(a, query, 0, 0, false).run();
            assertTrue(status(panel).contains("removed"));
            assertTrue(bridge.catalogFor(a).objects().isEmpty());
            bridge.editorSelected(b);
            assertEquals("40", results(panel).getValueAt(0, 0));
            disconnect(panel);
        } finally {
            manager.closeFile(a);
            manager.closeFile(b);
            bridge.bindFile(a, null);
            bridge.bindFile(b, null);
            panel.dispose();
            sources.loadState(previous);
            Files.deleteIfExists(firstDatabase);
            Files.deleteIfExists(secondDatabase);
        }
    }

    private static String status(DatabasesPanel panel) {
        return find(panel, JLabel.class,
                item -> "Database status".equals(item.getAccessibleContext().getAccessibleName())).getText();
    }

    public void testReadOnlyBrowserKeepsDraftAndOriginalRowWhenPagingAndClosing() throws Exception {
        var driver = Path.of(System.getProperty("karyoforge.database.sqlite.driver"));
        var database = fixture(driver, "catalog_marker", 10);
        var sources = new DatabaseSources();
        var id = sources.save(null, new SqliteSource("Editable", database, driver, true));
        sources.saveLimits(id, new ResultLimits(2, 6, 8192, 128, 8, 16), DatabaseTimeouts.DEFAULT);
        var bridge = getProject().getService(DatabaseEditorBridge.class);
        var workspace = new DatabaseSessionPanel(getProject(), sources.profile(id), bridge, () -> {});
        try {
            find(workspace.actionButtons(), JButton.class, button -> "Connect".equals(button.getText())).doClick();
            await(workspace::connected);
            var object = new SchemaObject("samples", "table");
            workspace.openInlineTable(object);
            var data = find(workspace, JTable.class, grid -> "Database table data".equals(grid.getAccessibleContext().getAccessibleName()));
            await(() -> !workspace.busy() && data.getRowCount() == 2);
            data.setRowSelectionInterval(0, 0);
            find(workspace, JButton.class, button -> "Delete Row".equals(button.getText())).doClick();
            var apply = find(workspace, JButton.class, button -> "Review & Apply".equals(button.getText()));
            assertTrue(apply.isEnabled());
            assertEquals("Delete", data.getValueAt(0, 0));
            var provider = new DatabaseTableEditorProvider();
            var browser = (DatabaseTableEditor) provider.createEditor(getProject(), new DatabaseTableFile(workspace, object));
            try {
                browser.selectNotify();
                await(() -> !workspace.busy() && browser.hasNext());
                var grid = find(browser.getComponent(), JTable.class,
                        item -> "Table editor rows".equals(item.getAccessibleContext().getAccessibleName()));
                assertEquals("10", grid.getValueAt(0, 0));
                find(browser.getComponent(), JButton.class, button -> "Next Page".equals(button.getText())).doClick();
                await(() -> !workspace.busy() && grid.getRowCount() == 1);
                assertEquals("12", grid.getValueAt(0, 0));
                assertEquals("10", data.getValueAt(0, 1));
                assertEquals("Delete", data.getValueAt(0, 0));
                assertTrue(apply.isEnabled());
            } finally {
                browser.dispose();
            }
            assertTrue(apply.isEnabled());
            assertEquals("Delete", data.getValueAt(0, 0));
            data.setRowSelectionInterval(0, 0);
            find(workspace, JButton.class, button -> "Discard Row Draft".equals(button.getText())).doClick();
            assertFalse(apply.isEnabled());
            find(workspace.actionButtons(), JButton.class, button -> "Disconnect".equals(button.getText())).doClick();
            await(() -> !workspace.connected());
        } finally {
            workspace.dispose();
            bridge.forgetCatalog(id);
            Files.deleteIfExists(database);
        }
    }

    private static Path fixture(Path driver, String catalogMarker, int firstValue) throws Exception {
        var database = Files.createTempFile("karyoforge-editor-source-", ".sqlite");
        try (var lease = DriverLease.open(driver, "org.sqlite.JDBC");
             var connection = lease.driver().connect("jdbc:sqlite:" + database, new Properties());
             var statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE samples (id INTEGER PRIMARY KEY)");
            statement.executeUpdate("CREATE TABLE " + catalogMarker + " (id INTEGER)");
            statement.executeUpdate("INSERT INTO samples VALUES (" + firstValue + "),("
                    + (firstValue + 1) + "),(" + (firstValue + 2) + ")");
        }
        return database;
    }

    private static void connect(DatabasesPanel panel) throws InterruptedException {
        button(panel, "Connect").doClick();
        await(() -> button(panel, "Disconnect").isEnabled());
    }

    private static void disconnect(DatabasesPanel panel) throws InterruptedException {
        button(panel, "Disconnect").doClick();
        await(() -> button(panel, "Connect").isEnabled());
    }

    private static JButton nextPage(DatabasesPanel panel) { return button(panel, "Next Result Page"); }

    private static JButton button(DatabasesPanel panel, String label) {
        return find(panel, JButton.class, item -> item.getText().equals(label));
    }

    private static JTable results(DatabasesPanel panel) {
        return find(panel, JTable.class, grid -> "Database query results".equals(grid.getAccessibleContext().getAccessibleName()));
    }

    private static void await(BooleanSupplier ready) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (!ready.getAsBoolean() && System.nanoTime() < deadline) {
            UIUtil.dispatchAllInvocationEvents();
            Thread.sleep(10);
        }
        assertTrue("The database workspace did not reach the expected state.", ready.getAsBoolean());
    }

    private static <T extends Component> T find(Component component, Class<T> type, Predicate<T> test) {
        if (type.isInstance(component) && test.test(type.cast(component))) return type.cast(component);
        if (component instanceof Container container) {
            for (var child : container.getComponents()) {
                T result = find(child, type, test);
                if (result != null) return result;
            }
        }
        return null;
    }
}
