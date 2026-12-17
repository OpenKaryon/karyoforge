package org.openkaryon.karyoforge.settings;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.externalSystem.autoimport.AutoImportProjectTracker;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectAware;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectId;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectListener;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectReloadContext;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectTracker;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectTrackerSettings;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectTrackerSettings.AutoReloadType;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemRefreshStatus;
import com.intellij.openapi.externalSystem.autolink.ExternalSystemUnlinkedProjectSettings;
import com.intellij.openapi.externalSystem.model.ProjectSystemId;
import com.intellij.openapi.util.registry.Registry;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.util.xmlb.XmlSerializer;
import org.jetbrains.annotations.NotNull;

import java.awt.Component;
import java.awt.Container;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public final class BuildImportDefaultsIntegrationTest extends BasePlatformTestCase {
    private BuildImportPreferences preferences;
    private BuildImportPreferences.Snapshot previousPreferences;
    private ProjectBuildImportDefaults defaults;
    private ProjectBuildImportDefaults.Snapshot previousProject;
    private ExternalSystemUnlinkedProjectSettings linking;
    private ExternalSystemProjectTrackerSettings tracking;
    private boolean previousLinking;
    private AutoReloadType previousTracking;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        preferences = BuildImportPreferences.getInstance();
        previousPreferences = preferences.getState();
        preferences.loadState(new BuildImportPreferences.Snapshot());
        defaults = getProject().getService(ProjectBuildImportDefaults.class);
        previousProject = defaults.getState();
        defaults.loadState(new ProjectBuildImportDefaults.Snapshot());
        linking = ExternalSystemUnlinkedProjectSettings.getInstance(getProject());
        previousLinking = linking.isEnabledAutoLink();
        linking.setEnabledAutoLink(true);
        tracking = ExternalSystemProjectTrackerSettings.getInstance(getProject());
        previousTracking = tracking.getAutoReloadType();
        tracking.setAutoReloadType(AutoReloadType.SELECTIVE);
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            linking.setEnabledAutoLink(previousLinking);
            tracking.setAutoReloadType(previousTracking);
            defaults.loadState(previousProject);
            preferences.loadState(previousPreferences);
        } finally {
            super.tearDown();
        }
    }

    public void testRestoresSavedOriginalSettings() {
        defaults.apply();
        assertFalse(linking.isEnabledAutoLink());
        assertEquals(AutoReloadType.NONE, tracking.getAutoReloadType());
        var encoded = XmlSerializer.serialize(defaults.getState());
        defaults.loadState(XmlSerializer.deserialize(encoded, ProjectBuildImportDefaults.Snapshot.class));
        disable();
        defaults.apply();
        assertTrue(linking.isEnabledAutoLink());
        assertEquals(AutoReloadType.SELECTIVE, tracking.getAutoReloadType());
        assertNull(defaults.getState().previousAutoLink);
        assertNull(defaults.getState().previousAutoReload);
    }

    public void testRepeatedApplyAndDisablePreserveManualEdits() {
        defaults.apply();
        linking.setEnabledAutoLink(true);
        tracking.setAutoReloadType(AutoReloadType.ALL);
        defaults.apply();
        assertTrue(linking.isEnabledAutoLink());
        assertEquals(AutoReloadType.ALL, tracking.getAutoReloadType());
        disable();
        defaults.apply();
        assertTrue(linking.isEnabledAutoLink());
        assertEquals(AutoReloadType.ALL, tracking.getAutoReloadType());
    }

    public void testClosingPreservesExistingOptOutAndManualReloadChange() {
        linking.setEnabledAutoLink(false);
        defaults.apply();
        tracking.setAutoReloadType(AutoReloadType.ALL);
        defaults.restoreBeforeSave();
        defaults.restoreBeforeSave();
        assertFalse(linking.isEnabledAutoLink());
        assertEquals(AutoReloadType.ALL, tracking.getAutoReloadType());
        assertNull(defaults.getState().previousAutoLink);
        assertNull(defaults.getState().previousAutoReload);
        assertTrue(preferences.requiresExplicitImport());
    }

    public void testClosingDoesNotTriggerPendingBuild() {
        Registry.get("external.system.auto.import.disabled").setValue(false, getTestRootDisposable());
        AutoImportProjectTracker.Companion.enableAutoReloadInTests(getTestRootDisposable());
        var tracker = (AutoImportProjectTracker) ExternalSystemProjectTracker.getInstance(getProject());
        tracker.setDispatcherMergingSpan(0);
        var file = myFixture.addFileToProject("pending.build", "value = 1\n").getVirtualFile();
        var build = new TrackedBuild(file.getPath());
        tracking.setAutoReloadType(AutoReloadType.ALL);
        defaults.apply();
        tracker.register(build, getTestRootDisposable());
        tracker.activate(build.getProjectId());
        tracker.markDirty(build.getProjectId());
        tracker.scheduleChangeProcessing();
        PlatformTestUtil.waitForAlarm(500);
        assertEquals(0, build.reloads.get());
        defaults.restoreBeforeSave();
        assertEquals(AutoReloadType.ALL, tracking.getAutoReloadType());
        assertTrue(linking.isEnabledAutoLink());
        // Simulate cancellation after the final save. The project is still open.
        PlatformTestUtil.waitWithEventsDispatching("Restore the policy after a cancelled close",
                () -> tracking.getAutoReloadType() == AutoReloadType.NONE, 5);
        assertFalse(linking.isEnabledAutoLink());
        PlatformTestUtil.waitForAlarm(500);
        assertEquals(0, build.reloads.get());
        tracker.scheduleProjectRefresh();
        PlatformTestUtil.waitWithEventsDispatching("Explicit refresh remains available",
                () -> build.reloads.get() == 1, 5);
        assertTrue(build.explicitReload);
    }

    public void testSettingsSavePreferenceOnlyOnApply() {
        var page = new BuildImportConfigurable();
        try {
            var checkbox = checkbox(page.createComponent());
            assertNotNull(checkbox);
            assertTrue(checkbox.isSelected());
            checkbox.setSelected(false);
            assertTrue(page.isModified());
            assertTrue(preferences.requiresExplicitImport());
            page.reset();
            assertFalse(page.isModified());
            checkbox.setSelected(false);
            page.apply();
            assertFalse(preferences.requiresExplicitImport());
            assertFalse(page.isModified());
        } finally {
            page.disposeUIResources();
        }
    }

    public void testNativeTrackerAcceptsExplicitReloadWithoutAutomaticReload() {
        Registry.get("external.system.auto.import.disabled").setValue(false, getTestRootDisposable());
        AutoImportProjectTracker.Companion.enableAutoReloadInTests(getTestRootDisposable());
        var tracker = (AutoImportProjectTracker) ExternalSystemProjectTracker.getInstance(getProject());
        tracker.setDispatcherMergingSpan(0);
        var file = myFixture.addFileToProject("fixture.build", "value = 1\n").getVirtualFile();
        var build = new TrackedBuild(file.getPath());
        defaults.apply();
        tracker.register(build, getTestRootDisposable());
        tracker.activate(build.getProjectId());
        tracker.scheduleChangeProcessing();
        PlatformTestUtil.waitForAlarm(500);
        assertEquals(0, build.reloads.get());
        tracker.scheduleProjectRefresh();
        PlatformTestUtil.waitWithEventsDispatching("Native Reload must remain available", () -> build.reloads.get() == 1, 10);
        assertTrue(build.explicitReload);
    }

    private void disable() {
        var snapshot = new BuildImportPreferences.Snapshot();
        snapshot.requireExplicitImport = false;
        preferences.loadState(snapshot);
    }

    private static JBCheckBox checkbox(Component component) {
        if (component instanceof JBCheckBox checkBox) return checkBox;
        if (component instanceof Container container) {
            for (var child : container.getComponents()) {
                var match = checkbox(child);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static final class TrackedBuild implements ExternalSystemProjectAware {
        private final String filePath;
        private final ExternalSystemProjectId id;
        private ExternalSystemProjectListener listener;
        private final AtomicInteger reloads = new AtomicInteger();
        private volatile boolean explicitReload;

        private TrackedBuild(String filePath) {
            this.filePath = filePath;
            id = new ExternalSystemProjectId(new ProjectSystemId("KaryoForgeBuildFixture"), filePath);
        }

        @Override
        public @NotNull ExternalSystemProjectId getProjectId() {
            return id;
        }

        @Override
        public @NotNull Set<String> getSettingsFiles() {
            return Set.of(filePath);
        }

        @Override
        public void subscribe(@NotNull ExternalSystemProjectListener listener, @NotNull Disposable parent) {
            this.listener = listener;
        }

        @Override
        public void reloadProject(@NotNull ExternalSystemProjectReloadContext context) {
            listener.onProjectReloadStart();
            explicitReload = context.isExplicitReload();
            reloads.incrementAndGet();
            listener.onProjectReloadFinish(ExternalSystemRefreshStatus.SUCCESS);
        }
    }
}
