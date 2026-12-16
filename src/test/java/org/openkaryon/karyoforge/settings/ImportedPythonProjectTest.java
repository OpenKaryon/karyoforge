package org.openkaryon.karyoforge.settings;

import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.impl.RunManagerImpl;
import com.intellij.openapi.util.JDOMUtil;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.jetbrains.python.run.PythonRunConfiguration;
import kotlin.Unit;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** Exercise the platform's shared .run serializer and our default storage listener together. */
public final class ImportedPythonProjectTest extends BasePlatformTestCase {
    private static final String ARGS = "--sample \"Привет мир\" --threads 2";
    private static final String TYPE = "PythonConfigurationType";
    private static final String CONFIG = """
            <component name="ProjectRunConfigurationManager">
              <configuration default="false" name="Shared analysis" type="PythonConfigurationType" factoryName="Python">
                <option name="SCRIPT_NAME" value="$PROJECT_DIR$/analysis.py"/>
                <option name="PARAMETERS" value="--sample &quot;Привет мир&quot; --threads 2"/>
                <option name="WORKING_DIRECTORY" value="$PROJECT_DIR$"/>
                <option name="IS_MODULE_SDK" value="true"/>
                <option name="ADD_CONTENT_ROOTS" value="false"/>
                <option name="ADD_SOURCE_ROOTS" value="true"/>
                <envs><env name="INPUT_DIR" value="relative/data set"/></envs>
                <method v="2"/>
              </configuration>
            </component>
            """;

    @Override protected TempDirTestFixture createTempDirTestFixture() { return new TempDirTestFixtureImpl(); }

    public void testImportedSharedRunKeepsItsPathAndOptionsAcrossNativeSave() throws Exception {
        var content = myFixture.getTempDirFixture().findOrCreateDir("shared project");
        PsiTestUtil.addContentRoot(getModule(), content);
        try {
            checkSharedRun(Path.of(content.getPath()));
        } finally {
            PsiTestUtil.removeContentEntry(getModule(), content);
        }
    }

    private void checkSharedRun(Path root) throws Exception {
        var adjacent = projectFiles(root);
        Path run = write(root, ".run/Shared analysis.run.xml", CONFIG);
        var manager = RunManagerImpl.getInstanceImpl(getProject());
        getProject().getService(ProjectRunStorage.class);
        var loaded = deserialize(manager, run);
        var first = python(loaded);
        assertNull(first.getInterpreterOptions());
        assertEquals(CONFIG, Files.readString(run));
        loaded.storeInArbitraryFileInProject(FileUtil.toSystemIndependentName(run.toString()));
        manager.addConfiguration(loaded);
        try {
            assertTrue(loaded.isStoredInArbitraryFileInProject());
            assertEquals(run, Path.of(loaded.getPathIfStoredInArbitraryFileInProject()));
            // Force a write. Re-reading an untouched input file would give a false positive.
            first.setScriptParameters("--temporary");
            manager.fireRunConfigurationChanged(loaded);
            save(manager);
            assertTrue(Files.readString(run).contains("--temporary"));
            first.setScriptParameters(ARGS);
            manager.fireRunConfigurationChanged(loaded);
            save(manager);
            var xml = JDOMUtil.load(run);
            assertEquals("ProjectRunConfigurationManager", xml.getAttributeValue("name"));
            assertEquals(1, xml.getChildren("configuration").size());
            assertEquals(TYPE, xml.getChild("configuration").getAttributeValue("type"));
            assertTrue(Files.readString(run).contains("$PROJECT_DIR$"));
            var after = python(deserialize(manager, run));
            assertEquals(first.getScriptName(), after.getScriptName());
            assertEquals(first.getWorkingDirectory(), after.getWorkingDirectory());
            assertEquals(first.getEnvs(), after.getEnvs());
            assertTrue(after.getInterpreterOptions() == null || after.getInterpreterOptions().isEmpty());
            try (var files = Files.list(run.getParent())) {
                assertEquals(java.util.List.of(run), files.toList());
            }
            for (var entry : adjacent.entrySet()) {
                assertTrue(entry.getKey().toString(), Arrays.equals(entry.getValue(), Files.readAllBytes(entry.getKey())));
            }
        } finally {
            manager.removeConfiguration(loaded);
        }
    }

    private static void save(RunManagerImpl manager) throws Exception {
        var save = AppExecutorUtil.getAppExecutorService().submit(() -> BuildersKt.<Unit>runBlocking(
                EmptyCoroutineContext.INSTANCE, (scope, continuation) -> manager.save(continuation)));
        PlatformTestUtil.waitForFuture(save, 30_000);
    }

    private static RunnerAndConfigurationSettings deserialize(RunManagerImpl manager, Path file) throws Exception {
        var settings = manager.loadConfiguration(JDOMUtil.load(file).getChild("configuration"), true);
        assertNotNull(settings);
        return settings;
    }

    private static PythonRunConfiguration python(RunnerAndConfigurationSettings settings) {
        assertInstanceOf(settings.getConfiguration(), PythonRunConfiguration.class);
        var configuration = (PythonRunConfiguration) settings.getConfiguration();
        assertEquals(ARGS, configuration.getScriptParameters());
        assertEquals("relative/data set", configuration.getEnvs().get("INPUT_DIR"));
        assertTrue(configuration.isUseModuleSdk());
        assertFalse(configuration.shouldAddContentRoots());
        assertTrue(configuration.shouldAddSourceRoots());
        return configuration;
    }

    private static Map<Path, byte[]> projectFiles(Path root) throws Exception {
        var originals = new LinkedHashMap<Path, byte[]>();
        for (var file : Map.of(
                ".idea/misc.xml", "<project version=\"4\"><component name=\"ProjectRootManager\" project-jdk-name=\"Shared Python\" project-jdk-type=\"Python SDK\"/></project>\n",
                ".idea/workspace.xml", "<project version=\"4\"><component name=\"OtherPlugin\"><option name=\"keep\" value=\"Ω\"/></component></project>\n",
                "existing.iml", "<module type=\"PYTHON_MODULE\" version=\"4\"><component name=\"NewModuleRootManager\"><orderEntry type=\"inheritedJdk\"/></component></module>\n",
                "analysis.py", "print('unchanged')\n").entrySet()) {
            var path = write(root, file.getKey(), file.getValue());
            originals.put(path, Files.readAllBytes(path));
        }
        return originals;
    }

    private static Path write(Path root, String relative, String text) throws Exception {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, text);
    }
}
