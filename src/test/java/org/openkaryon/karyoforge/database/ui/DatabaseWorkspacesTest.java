package org.openkaryon.karyoforge.database.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.intellij.util.xmlb.XmlSerializer;
import org.openkaryon.karyoforge.database.core.DatabaseTimeouts;
import org.openkaryon.karyoforge.database.core.MysqlSource;
import org.openkaryon.karyoforge.database.core.PostgresqlSource;
import org.openkaryon.karyoforge.database.core.ResultLimits;
import org.openkaryon.karyoforge.database.core.SqliteSource;

import javax.accessibility.Accessible;
import javax.swing.JComboBox;
import javax.swing.JTextArea;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;

public final class DatabaseWorkspacesTest extends BasePlatformTestCase {
    @Override protected TempDirTestFixture createTempDirTestFixture() { return new TempDirTestFixtureImpl(); }

    public void testSqlBindingsSurviveXmlTransferWithoutFallingBackToAnotherSource() {
        var root = Path.of(getProject().getBasePath());
        var sources = new DatabaseSources();
        var pg = sources.save(null, new PostgresqlSource("Lab", "pg.example", 5432, "demo", "alice",
                root.resolve("pg.jar"), false, root.resolve("postgres.pem")));
        var mysql = sources.save(null, new MysqlSource("Lab", "mysql.example", 3306, "demo", "bob",
                root.resolve("mysql.jar"), false, MysqlSource.Variant.MYSQL, root.resolve("mysql.pem")));
        var first = myFixture.addFileToProject("one/analysis.sql", "SELECT 1").getVirtualFile();
        var second = myFixture.addFileToProject("two/analysis.sql", "SELECT 2").getVirtualFile();
        var bindings = new SqlFileBindings();
        bindings.bind(first, pg);
        bindings.bind(second, mysql);
        var workspace = XmlSerializer.serialize(bindings.getState());
        var text = com.intellij.openapi.util.JDOMUtil.writeElement(workspace);
        assertFalse(text.contains("SELECT"));
        assertFalse(text.contains("alice"));
        assertFalse(text.contains("mysql.pem"));
        var restored = new SqlFileBindings();
        restored.loadState(XmlSerializer.deserialize(workspace, SqlFileBindings.Snapshot.class));
        var connections = new DatabaseSources();
        var profiles = XmlSerializer.serialize(sources.getState());
        connections.loadState(XmlSerializer.deserialize(profiles, DatabaseSources.Snapshot.class));
        var picker = new com.intellij.openapi.ui.ComboBox<>(connections.profiles().toArray(DatabaseSources.Profile[]::new));
        DatabaseSourcePresentation.configure(picker, connections.profiles());
        var list = new javax.swing.JList<DatabaseSources.Profile>();
        var renderer = picker.getRenderer();
        var pgLabel = ((javax.swing.JLabel) renderer.getListCellRendererComponent(list, connections.profile(pg), 0, false, false)).getText();
        var mysqlLabel = ((javax.swing.JLabel) renderer.getListCellRendererComponent(list, connections.profile(mysql), 1, false, false)).getText();
        assertTrue(pgLabel, pgLabel.contains("pg.example:5432/demo · TLS"));
        assertTrue(mysqlLabel, mysqlLabel.contains("mysql.example:3306/demo · TLS"));
        assertFalse(pgLabel.contains("alice"));
        assertFalse(mysqlLabel.contains("bob"));
        assertEquals(sources.profile(pg), connections.profile(restored.find(first).sourceId()));
        assertEquals(sources.profile(mysql), connections.profile(restored.find(second).sourceId()));
        connections.remove(mysql);
        assertNull(connections.profile(restored.find(second).sourceId()));
        assertNotNull(connections.profile(restored.find(first).sourceId()));
    }

    public void testDuplicateSourceIdsDoNotPreselectAnotherConnection() {
        var sources = ApplicationManager.getApplication().getService(DatabaseSources.class);
        var baseline = sources.getState();
        var root = Path.of(getProject().getBasePath());
        try {
            var copy = new DatabaseSources();
            var a = copy.save(null, new SqliteSource("A", root.resolve("a.db"), root.resolve("driver.jar")));
            copy.save(null, new SqliteSource("B", root.resolve("b.db"), root.resolve("driver.jar")));
            copy.save(null, new SqliteSource("C", root.resolve("c.db"), root.resolve("driver.jar")));
            var state = copy.getState();
            state.entries.get(1).id = a;
            sources.loadState(state);
            var panel = new DatabasesPanel(getProject());
            try {
                var picker = find(panel, JComboBox.class, "Database data sources");
                assertEquals(1, picker.getItemCount());
                assertNull(picker.getSelectedItem());
                picker.setSelectedIndex(0);
                assertEquals("C", picker.getSelectedItem().toString());
            } finally {
                panel.dispose();
            }
        } finally {
            sources.loadState(baseline);
        }
    }

    public void testSwitchingSourcesKeepsIndependentEditorsAndRemembersTheSelection() {
        var sources = ApplicationManager.getApplication().getService(DatabaseSources.class);
        var baseline = sources.getState();
        var projectHome = Path.of(getProject().getBasePath());
        try {
            sources.loadState(new DatabaseSources.Snapshot());
            sources.save(null, new SqliteSource("First source", projectHome.resolve("first.sqlite"), projectHome.resolve("driver.jar")));
            sources.save(null, new SqliteSource("Second source", projectHome.resolve("second.sqlite"), projectHome.resolve("driver.jar")));
            var panel = new DatabasesPanel(getProject());
            try {
                var picker = find(panel, JComboBox.class, "Database data sources");
                var first = find(panel, JTextArea.class, "SQL statement");
                first.setText("SELECT 17");
                picker.setSelectedIndex(1);
                var second = find(panel, JTextArea.class, "SQL statement");
                assertNotSame(first, second);
                second.setText("SELECT 42");
                picker.setSelectedIndex(0);
                assertEquals("SELECT 17", find(panel, JTextArea.class, "SQL statement").getText());
                picker.setSelectedIndex(1);
                assertEquals("SELECT 42", find(panel, JTextArea.class, "SQL statement").getText());
            } finally {
                panel.dispose();
            }

            var reopened = new DatabasesPanel(getProject());
            try {
                assertEquals("Second source", find(reopened, JComboBox.class, "Database data sources").getSelectedItem().toString());
            } finally {
                reopened.dispose();
            }
        } finally {
            sources.loadState(baseline);
        }
    }

    public void testReloadsSavedLimitsAndDefaultsForEarlierProfiles() {
        var sources = new DatabaseSources();
        var home = Path.of(getProject().getBasePath());
        var source = new SqliteSource("Owned source", home.resolve("fixture.sqlite"), home.resolve("driver.jar"));
        String current = sources.save(null, source);
        String previous = sources.save(null, source);
        var limits = new ResultLimits(75, 350, 2048, 32, 32, 40);
        var timeouts = new DatabaseTimeouts(9, 6);
        sources.saveLimits(current, limits, timeouts);
        sources.save(current, new SqliteSource("Renamed", source.database(), source.driver()));
        var reopened = new DatabaseSources();
        reopened.loadState(sources.getState());
        assertEquals(limits, reopened.profiles().stream().filter(profile -> profile.id().equals(current)).findFirst().orElseThrow().limits());
        assertEquals(timeouts, reopened.profiles().stream().filter(profile -> profile.id().equals(current)).findFirst().orElseThrow().timeouts());
        assertEquals(ResultLimits.DEFAULT,
                reopened.profiles().stream().filter(profile -> profile.id().equals(previous)).findFirst().orElseThrow().limits());
    }

    private static <T extends Component & Accessible> T find(Component component, Class<T> type, String name) {
        if (type.isInstance(component) && name.equals(type.cast(component).getAccessibleContext().getAccessibleName())) {
            return type.cast(component);
        }
        if (component instanceof Container container) {
            for (var child : container.getComponents()) {
                T result = find(child, type, name);
                if (result != null) return result;
            }
        }
        return null;
    }
}
