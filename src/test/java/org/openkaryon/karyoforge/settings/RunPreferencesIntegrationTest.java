package org.openkaryon.karyoforge.settings;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.openapi.options.advanced.AdvancedSettings;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.util.xmlb.XmlSerializer;
import com.jetbrains.python.run.PythonConfigurationType;

import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;

public final class RunPreferencesIntegrationTest extends BasePlatformTestCase {
    private RunPreferences.Snapshot previous;
    private int previousLimit;
    private RunManager manager;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        var preferences = RunPreferences.getInstance();
        previous = preferences.getState();
        previousLimit = AdvancedSettings.getInt(RunPreferences.TEMPORARY_LIMIT_KEY);
        preferences.loadState(new RunPreferences.Snapshot());
        manager = RunManager.getInstance(getProject());
        getProject().getService(ProjectRunStorage.class);
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            for (var settings : manager.getAllSettings()) {
                manager.removeConfiguration(settings);
            }
            AdvancedSettings.setInt(RunPreferences.TEMPORARY_LIMIT_KEY, previousLimit);
            RunPreferences.getInstance().loadState(previous);
        } finally {
            super.tearDown();
        }
    }

    public void testSavedRunsGetDistinctPortablePathsAndManualEditsArePreserved() {
        var first = run("a/b");
        var second = run("a\\b");
        manager.addConfiguration(first);
        manager.addConfiguration(second);
        var path = projectFile(first);
        assertEquals(Path.of(getProject().getBasePath(), ".run"), path.getParent());
        assertTrue(path.getFileName().toString().endsWith(".run.xml"));
        assertEquals(path.getParent(), projectFile(second).getParent());
        assertFalse(path.equals(projectFile(second)));
        first.storeInLocalWorkspace();
        manager.addConfiguration(first);
        assertTrue(first.isStoredInLocalWorkspace());
    }

    public void testTemporaryRunIsLocalUntilMakeStable() {
        var temporary = run("Temporary script");
        manager.setTemporaryConfiguration(temporary);
        assertTrue(temporary.isTemporary());
        assertTrue(temporary.isStoredInLocalWorkspace());
        manager.makeStable(temporary);
        assertFalse(temporary.isTemporary());
        assertEquals(".run", projectFile(temporary).getParent().getFileName().toString());
    }

    public void testExplicitProjectStorageWinsForNewAndPromotedRuns() {
        var chosen = run("Chosen storage");
        chosen.storeInDotIdeaFolder();
        manager.addConfiguration(chosen);
        assertTrue(chosen.isStoredInDotIdeaFolder());
        var temporary = run("Chosen on save");
        manager.setTemporaryConfiguration(temporary);
        temporary.storeInDotIdeaFolder();
        manager.addConfiguration(temporary);
        assertFalse(temporary.isTemporary());
        assertTrue(temporary.isStoredInDotIdeaFolder());
    }

    public void testPreferencesAffectFutureSavesWithoutMovingRuns() {
        var preferences = RunPreferences.getInstance();
        var first = run("Shared before disable");
        manager.addConfiguration(first);
        var path = projectFile(first);
        var pending = run("Saved while disabled");
        manager.setTemporaryConfiguration(pending);
        preferences.apply(false, false);
        manager.makeStable(pending);
        assertTrue(pending.isStoredInLocalWorkspace());
        var disabled = run("Created while disabled");
        manager.setTemporaryConfiguration(disabled);
        var local = run("Permanent while disabled");
        manager.addConfiguration(local);
        preferences.apply(true, false);
        manager.makeStable(disabled);
        manager.addConfiguration(local);
        assertTrue(disabled.isStoredInLocalWorkspace());
        assertTrue(local.isStoredInLocalWorkspace());
        assertEquals(path, projectFile(first));
        var enabled = run("New shared run");
        manager.addConfiguration(enabled);
        assertTrue(enabled.isStoredInArbitraryFileInProject());
    }

    public void testRaisedLimitKeepsRunsAndRestoresAcrossStateRoundTrip() {
        var key = RunPreferences.TEMPORARY_LIMIT_KEY;
        var preferences = RunPreferences.getInstance();
        assertEquals(5, AdvancedSettings.getDefaultInt(key));
        AdvancedSettings.setInt(key, 5);
        preferences.applyTemporaryLimit();
        assertEquals(25, AdvancedSettings.getInt(key));
        for (int i = 0; i < 8; i++) {
            manager.setTemporaryConfiguration(run("Temporary " + i));
        }
        assertEquals(8, manager.getTempConfigurationsList().size());
        var encoded = XmlSerializer.serialize(preferences.getState());
        preferences.loadState(XmlSerializer.deserialize(encoded, RunPreferences.Snapshot.class));
        preferences.apply(true, false);
        assertEquals(5, AdvancedSettings.getInt(key));
        assertEquals(-1, preferences.getState().previousTemporaryLimit);
    }

    public void testCustomAndLaterManualLimitsArePreserved() {
        var key = RunPreferences.TEMPORARY_LIMIT_KEY;
        var preferences = RunPreferences.getInstance();
        AdvancedSettings.setInt(key, 12);
        preferences.applyTemporaryLimit();
        assertEquals(12, AdvancedSettings.getInt(key));
        AdvancedSettings.setInt(key, 5);
        preferences.applyTemporaryLimit();
        AdvancedSettings.setInt(key, 9);
        preferences.applyTemporaryLimit();
        assertEquals(9, AdvancedSettings.getInt(key));
        preferences.apply(true, false);
        assertEquals(9, AdvancedSettings.getInt(key));
        assertEquals(-1, preferences.getState().previousTemporaryLimit);
    }

    public void testSettingsApplyBothPreferencesAndResetDiscardsDraft() {
        var key = RunPreferences.TEMPORARY_LIMIT_KEY;
        var preferences = RunPreferences.getInstance();
        AdvancedSettings.setInt(key, 5);
        preferences.applyTemporaryLimit();
        var page = new RunSettingsConfigurable();
        try {
            var panel = page.createComponent();
            var storage = checkbox(panel, "Store new saved run configurations in project files");
            var limit = checkbox(panel, "Keep up to 25 temporary run configurations");
            assertNotNull(storage);
            assertNotNull(limit);
            assertTrue(storage.isSelected());
            assertTrue(limit.isSelected());
            storage.setSelected(false);
            limit.setSelected(false);
            assertTrue(page.isModified());
            assertTrue(preferences.storesNewRunsInProject());
            assertEquals(25, AdvancedSettings.getInt(key));
            page.reset();
            assertFalse(page.isModified());
            storage.setSelected(false);
            limit.setSelected(false);
            page.apply();
            assertFalse(preferences.storesNewRunsInProject());
            assertEquals(5, AdvancedSettings.getInt(key));
            assertFalse(page.isModified());
        } finally {
            page.disposeUIResources();
        }
    }

    private RunnerAndConfigurationSettings run(String name) {
        return manager.createConfiguration(name, PythonConfigurationType.getInstance().getFactory());
    }

    private static Path projectFile(RunnerAndConfigurationSettings settings) {
        assertTrue(settings.isStoredInArbitraryFileInProject());
        return Path.of(settings.getPathIfStoredInArbitraryFileInProject());
    }

    private static JBCheckBox checkbox(Component component, String text) {
        if (component instanceof JBCheckBox checkbox && text.equals(checkbox.getText())) return checkbox;
        if (component instanceof Container container) {
            for (var child : container.getComponents()) {
                var match = checkbox(child, text);
                if (match != null) return match;
            }
        }
        return null;
    }
}
