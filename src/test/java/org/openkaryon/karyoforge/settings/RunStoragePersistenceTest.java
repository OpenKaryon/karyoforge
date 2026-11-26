package org.openkaryon.karyoforge.settings;

import com.intellij.execution.RunManager;
import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.options.advanced.AdvancedSettings;
import com.intellij.openapi.project.ex.ProjectManagerEx;
import com.intellij.openapi.startup.StartupManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.HeavyPlatformTestCase;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.jetbrains.python.run.PythonConfigurationType;
import kotlin.Unit;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;

import java.nio.file.Files;
import java.nio.file.Path;

public final class RunStoragePersistenceTest extends HeavyPlatformTestCase {
    public void testProjectOpeningKeepsExistingWorkspaceRunAndWritesNativeProjectRun() throws Exception {
        var preferences = RunPreferences.getInstance();
        var previous = preferences.getState();
        var key = RunPreferences.TEMPORARY_LIMIT_KEY;
        int previousLimit = AdvancedSettings.getInt(key);
        preferences.loadState(new RunPreferences.Snapshot());
        AdvancedSettings.setInt(key, 5);

        var directory = createTempDirectory().toPath().resolve("run storage project");
        Files.createDirectory(directory);
        var projects = ProjectManagerEx.getInstanceEx();
        var type = PythonConfigurationType.getInstance();
        try {
            var original = projects.newProject(directory, OpenProjectTask.build().asNewProject());
            assertNotNull(original);
            try {
                var manager = RunManager.getInstance(original);
                manager.addConfiguration(manager.createConfiguration("Existing local script", type.getFactory()));
                PlatformTestUtil.saveProject(original, true);
            } finally {
                WriteAction.run(() -> Disposer.dispose(original));
            }

            var opened = PlatformTestUtil.loadAndOpenProject(directory, getTestRootDisposable());
            var activities = StartupManager.getInstance(opened).getAllActivitiesPassedFuture();
            var startup = AppExecutorUtil.getAppExecutorService().submit(() -> BuildersKt.<Unit>runBlocking(
                    EmptyCoroutineContext.INSTANCE, (scope, continuation) -> activities.join(continuation)));
            PlatformTestUtil.waitForFuture(startup, 30_000);
            assertNotNull(opened.getServiceIfCreated(ProjectRunStorage.class));
            assertEquals(25, AdvancedSettings.getInt(key));

            var manager = RunManager.getInstance(opened);
            var existing = manager.findConfigurationByTypeAndName(type, "Existing local script");
            assertNotNull(existing);
            assertTrue(existing.isStoredInLocalWorkspace());
            manager.addConfiguration(existing);
            assertTrue(existing.isStoredInLocalWorkspace());

            var saved = manager.createConfiguration("Shared Python script", type.getFactory());
            manager.addConfiguration(saved);
            assertTrue(saved.isStoredInArbitraryFileInProject());
            var path = Path.of(saved.getPathIfStoredInArbitraryFileInProject());
            PlatformTestUtil.saveProject(opened, true);
            var xml = Files.readString(path);
            assertTrue(xml.contains("ProjectRunConfigurationManager"));
            assertTrue(xml.contains("Shared Python script"));
            assertTrue(xml.contains(type.getId()));
        } finally {
            AdvancedSettings.setInt(key, previousLimit);
            preferences.loadState(previous);
        }
    }
}
