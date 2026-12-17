package org.openkaryon.karyoforge.settings;

import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectTrackerSettings;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectTrackerSettings.AutoReloadType;
import com.intellij.openapi.externalSystem.autolink.ExternalSystemUnlinkedProjectSettings;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.project.ex.ProjectManagerEx;
import com.intellij.openapi.startup.StartupActivity;
import com.intellij.openapi.util.JDOMUtil;
import com.intellij.testFramework.ExtensionTestUtil;
import com.intellij.testFramework.HeavyPlatformTestCase;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.xmlb.XmlSerializer;
import org.jdom.Element;
import org.jetbrains.idea.maven.project.MavenWorkspacePersistedSettings;
import org.jetbrains.idea.maven.project.MavenWorkspaceSettingsComponent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

public final class BuildImportStartupTest extends HeavyPlatformTestCase {
    private BuildImportPreferences.Snapshot previous;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        var preferences = BuildImportPreferences.getInstance();
        previous = preferences.getState();
        preferences.loadState(new BuildImportPreferences.Snapshot());
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            BuildImportPreferences.getInstance().loadState(previous);
        } finally {
            super.tearDown();
        }
    }

    public void testNormalCloseDoesNotExportImportPolicyToOtherIdes() throws Exception {
        var directory = createTempDirectory().toPath();
        var idea = Files.createDirectories(directory.resolve(".idea"));
        var misc = idea.resolve("misc.xml");
        Files.writeString(misc, """
                <project version="4"><component name="OtherSettings"><option name="keep" value="Ω"/></component></project>
                """);
        var observation = checkAtStartup(directory);
        for (int i = 0; i < 2; i++) {
            observation.set(null);
            var project = open(directory);
            try {
                assertPolicyBeforeStartup(observation);
                PlatformTestUtil.saveProject(project, true);
                assertTrue(Files.readString(misc).contains("UnlinkedProjectSettings"));
                // Unit-test mode installs a no-op SaveAndSyncHandler. Drive the real
                // message bus, then persist the state explicitly as the desktop does.
                ApplicationManager.getApplication().getMessageBus().syncPublisher(ProjectManager.TOPIC)
                        .projectClosingBeforeSave(project);
                assertTrue(ExternalSystemUnlinkedProjectSettings.getInstance(project).isEnabledAutoLink());
                assertNull(project.getService(ProjectBuildImportDefaults.class).getState().previousAutoReload);
                PlatformTestUtil.saveProject(project, true);
            } finally {
                ProjectManagerEx.getInstanceEx().forceCloseProject(project);
            }
            String saved = Files.readString(misc);
            assertTrue(saved, saved.contains("Ω"));
            assertFalse(saved, saved.contains("UnlinkedProjectSettings"));
        }
    }

    public void testOpeningGradleDirectoryAppliesDefaultsBeforeStartupActivities() throws Exception {
        var directory = createTempDirectory().toPath();
        Files.writeString(directory.resolve("settings.gradle"), "rootProject.name = 'fixture'\n");
        Files.writeString(directory.resolve("build.gradle"), "plugins { id 'java' }\n");
        var observation = checkAtStartup(directory);
        var project = open(directory);
        try {
            assertPolicyBeforeStartup(observation);
        } finally {
            ProjectManagerEx.getInstanceEx().forceCloseProject(project);
        }
    }

    public void testMixedJvmProjectKeepsBuildFilesAndSharedLaunchersAcrossReopen() throws Exception {
        var directory = createTempDirectory().toPath();
        var originals = java.util.Map.of(
                "settings.gradle.kts", "rootProject.name = \"existing\"\n",
                "build.gradle.kts", "plugins { java }\n",
                "src/main/java/Main.java", "class Main { public static void main(String[] args) {} }\n",
                "src/main/kotlin/Sample.kt", "fun sample() = \"Ω\"\n",
                "pom.xml", """
                        <project xmlns="http://maven.apache.org/POM/4.0.0">
                          <modelVersion>4.0.0</modelVersion><groupId>example</groupId>
                          <artifactId>existing</artifactId><version>1</version>
                        </project>
                        """,
                ".run/Shared.run.xml", """
                        <component name="ProjectRunConfigurationManager">
                          <configuration name="Shared" type="Application" factoryName="Application">
                            <option name="MAIN_CLASS_NAME" value="Main" />
                            <option name="PROGRAM_PARAMETERS" value="--sample Ω" />
                            <method v="2" />
                          </configuration>
                        </component>
                        """);
        for (var entry : originals.entrySet()) {
            var path = directory.resolve(entry.getKey());
            Files.createDirectories(path.getParent());
            Files.writeString(path, entry.getValue());
        }
        var observation = checkAtStartup(directory);
        for (int attempt = 0; attempt < 2; attempt++) {
            observation.set(null);
            var project = open(directory);
            try {
                assertPolicyBeforeStartup(observation);
                project.getService(ProjectRunStorage.class);
                PlatformTestUtil.saveProject(project, true);
            } finally {
                ProjectManagerEx.getInstanceEx().forceCloseProject(project);
            }
            for (var entry : originals.entrySet()) {
                var file = directory.resolve(entry.getKey());
                if (entry.getKey().endsWith(".run.xml")) {
                    var config = JDOMUtil.load(file).getChild("configuration");
                    assertEquals("Application", config.getAttributeValue("type"));
                    assertEquals("Shared", config.getAttributeValue("name"));
                    assertTrue(config.getChildren("option").stream().anyMatch(option ->
                            "PROGRAM_PARAMETERS".equals(option.getAttributeValue("name"))
                                    && "--sample Ω".equals(option.getAttributeValue("value"))));
                } else {
                    assertEquals(entry.getKey(), entry.getValue(), Files.readString(file));
                }
            }
            try (var files = Files.list(directory.resolve(".run"))) {
                assertEquals(1L, files.count());
            }
        }
    }

    public void testLegacyMavenReloadValueSurvivesDisablingAfterReopen() throws Exception {
        var directory = createTempDirectory().toPath();
        Files.writeString(directory.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>org.openkaryon</groupId><artifactId>fixture</artifactId><version>1</version>
                </project>
                """);
        var state = new MavenWorkspacePersistedSettings();
        state.getImportingSettings().setImportAutomatically(true);
        var component = new Element("component").setAttribute("name", "MavenImportPreferences");
        XmlSerializer.serializeInto(state, component);
        Files.createDirectories(directory.resolve(".idea"));
        var workspace = directory.resolve(".idea/workspace.xml");
        Files.writeString(workspace, JDOMUtil.write(new Element("project").setAttribute("version", "4").addContent(component)));

        var observation = checkAtStartup(directory);
        var project = open(directory);
        try {
            assertPolicyBeforeStartup(observation);
            assertFalse(MavenWorkspaceSettingsComponent.getInstance(project).getSettings()
                    .getImportingSettings().isImportAutomatically());
            assertEquals("ALL", project.getService(ProjectBuildImportDefaults.class).getState().previousAutoReload);
            PlatformTestUtil.saveProject(project, true);
            assertTrue(Files.readString(workspace).contains("KaryoForgeBuildImportDefaults"));
        } finally {
            ProjectManagerEx.getInstanceEx().forceCloseProject(project);
        }

        var disabled = new BuildImportPreferences.Snapshot();
        disabled.requireExplicitImport = false;
        BuildImportPreferences.getInstance().loadState(disabled);
        var reopened = open(directory);
        try {
            assertEquals(AutoReloadType.ALL, ExternalSystemProjectTrackerSettings.getInstance(reopened).getAutoReloadType());
            assertNull(reopened.getService(ProjectBuildImportDefaults.class).getState().previousAutoReload);
        } finally {
            ProjectManagerEx.getInstanceEx().forceCloseProject(reopened);
        }
    }

    private AtomicReference<Boolean> checkAtStartup(Path directory) {
        var observation = new AtomicReference<Boolean>();
        var expectedPath = directory.toString().replace('\\', '/');
        StartupActivity.DumbAware probe = project -> {
            if (expectedPath.equals(project.getBasePath())) {
                observation.set(!ExternalSystemUnlinkedProjectSettings.getInstance(project).isEnabledAutoLink()
                        && ExternalSystemProjectTrackerSettings.getInstance(project).getAutoReloadType() == AutoReloadType.NONE);
            }
        };
        ExtensionTestUtil.addExtensions(ExtensionPointName.<StartupActivity>create("com.intellij.postStartupActivity"),
                List.of(probe), getTestRootDisposable());
        return observation;
    }

    private static void assertPolicyBeforeStartup(AtomicReference<Boolean> observation) {
        PlatformTestUtil.waitWithEventsDispatching("Post-startup probe must run", () -> observation.get() != null, 10);
        assertEquals(Boolean.TRUE, observation.get());
    }

    private static Project open(Path directory) {
        var project = ProjectManagerEx.getInstanceEx().openProject(directory, new OpenProjectTask(true, null, false, false));
        assertNotNull(project);
        return project;
    }
}
