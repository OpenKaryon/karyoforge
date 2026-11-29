package org.openkaryon.karyoforge.database.ui;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.UIUtil;
import org.openkaryon.karyoforge.database.core.SqliteSource;
import org.openkaryon.karyoforge.database.driver.DriverLease;
import org.openkaryon.karyoforge.usage.ApplicationUsagePreferences;
import org.openkaryon.karyoforge.usage.UsageSelection;
import org.openkaryon.karyoforge.usage.UsageUi;
import org.openkaryon.karyoforge.usage.UsageCatalog;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

public final class DatabaseUsageOwnershipTest extends BasePlatformTestCase {
    public void testRealSqliteConnectionTransactionsAndResultsSurviveChangingToGeneralEditing() throws Exception {
        var app = ApplicationUsagePreferences.getInstance(); var previous = app.getState();
        var local = org.openkaryon.karyoforge.usage.ProjectUsagePreferences.getInstance(getProject()); var oldLocal = local.getState();
        local.useApplicationDefaults(local.snapshot().revision());
        var driver = Path.of(System.getProperty("karyoforge.database.sqlite.driver"));
        var database = Files.createTempFile("karyoforge-usage-owned-", ".sqlite");
        try (var lease = DriverLease.open(driver, "org.sqlite.JDBC");
             var connection = lease.driver().connect("jdbc:sqlite:"+database, new Properties());
             var statement = connection.createStatement()) { statement.executeUpdate("CREATE TABLE samples (id INTEGER)"); }
        var sources = new DatabaseSources(); sources.save(null, new SqliteSource("Owned writable SQLite", database, driver, true));
        var panel = new DatabaseSessionPanel(getProject(), sources.profiles().getFirst(), getProject().getService(DatabaseEditorBridge.class), () -> {});
        try {
            app.finish(app.snapshot().revision(), new UsageSelection(Set.of("development"), Set.of("databases"), Set.of(), Map.of()));
            button(panel, "Connect").doClick(); await(panel::connected);
            app.finish(app.snapshot().revision(), UsageSelection.GENERAL);
            assertTrue(UsageUi.visible(getProject(), UsageCatalog.Capability.DATABASES, null)); assertTrue(panel.connected());
            assertTrue(button(panel, "Rollback").isEnabled()); assertTrue(button(panel, "Commit").isEnabled());
            var editor = getProject().getService(DatabaseEditorBridge.class).console(sources.profiles().getFirst().id(), "Owned", "");
            panel.runFromEditor(editor, "SELECT 17 AS retained_value", 0, 0, false); await(() -> !panel.busy());
            var results = find(panel, JTable.class, "Database query results"); assertEquals("17", results.getValueAt(0,0));
            button(panel, "Rollback").doClick(); await(() -> !panel.busy()); assertTrue(panel.connected());
            button(panel, "Disconnect").doClick(); await(() -> !panel.busy() && !panel.connected());
            assertEquals("Explicit disconnect retains its existing result-clearing behavior", 0, results.getRowCount());
            assertFalse(UsageUi.getInstance(getProject()).activeCapabilities().contains(UsageCatalog.Capability.DATABASES));
            assertTrue(app.snapshot().selection().modules().isEmpty());
        } finally {
            panel.dispose(); app.loadState(previous); local.loadState(oldLocal);
            await(() -> !com.intellij.openapi.application.ApplicationManager.getApplication().getService(DatabaseDriverCleanup.class).pending(sources.profiles().getFirst().id()));
            Files.deleteIfExists(database);
        }
    }
    private static JButton button(DatabaseSessionPanel panel, String text) {
        var found=findButton(panel.actionButtons(),text); if(found==null)found=findButton(panel,text);
        assertNotNull("Missing native database control: "+text,found); return found;
    }
    private static JButton findButton(Component root, String text) {
        if (root instanceof JButton button && text.equals(button.getText())) return button;
        if (root instanceof Container container) for (var child : container.getComponents()) { var found = findButton(child,text); if (found != null) return found; }
        return null;
    }
    private static <T extends Component> T find(Component root, Class<T> kind, String name) {
        if (kind.isInstance(root) && name.equals(root.getAccessibleContext().getAccessibleName())) return kind.cast(root);
        if (root instanceof Container container) for (var child : container.getComponents()) { var found = find(child,kind,name); if (found!=null) return found; }
        return null;
    }
    private static void await(BooleanSupplier ready) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while (!ready.getAsBoolean() && System.nanoTime()<end) { UIUtil.dispatchAllInvocationEvents(); Thread.sleep(10); }
        assertTrue("Owned database state did not settle",ready.getAsBoolean());
    }
}
