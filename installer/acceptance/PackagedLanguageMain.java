package org.openkaryon.karyoforge.qa;

import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.openapi.extensions.PluginId;
import org.junit.runner.JUnitCore;
import org.junit.runner.Description;
import org.junit.runner.notification.Failure;
import org.junit.runner.notification.RunListener;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

/** Bootstrap contains platform/test libraries only. Acceptance sources live in a separate test-only plugin. */
public final class PackagedLanguageMain {
    public static void main(String[] args) throws Exception {
        try {
            run(args);
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.exit(1);
        }
    }
    public static final class BootstrapApplicationTest extends BasePlatformTestCase {
        public void testInitialisePackagedApplication() {
            assertNotNull(getProject());
        }
    }
    private static void run(String[] args) throws Exception {
        var boot = new JUnitCore().run(BootstrapApplicationTest.class);
        if (!boot.wasSuccessful()) {
            for (var failure : boot.getFailures()) System.out.println(failure.getTrace());
            throw new AssertionError("Packaged test application bootstrap failed");
        }
        var descriptor = PluginManagerCore.getPlugin(PluginId.getId("karyoforge.qa.languages"));
        if (descriptor == null || !descriptor.isEnabled())
            throw new AssertionError("Acceptance plugin was not enabled");
        var loader = descriptor.getPluginClassLoader();
        if (!loader.getClass().getName().contains("PluginClassLoader"))
            throw new AssertionError(loader);
        String[][] targets = new String[][] {{"PythonCore", "com.jetbrains.python.run.PythonRunConfiguration"},
                {"com.intellij.java", "com.intellij.execution.application.ApplicationConfiguration"},
                {"JUnit", "com.intellij.execution.junit.JUnitConfiguration"},
                {"org.jetbrains.kotlin", "org.jetbrains.kotlin.idea.run.KotlinRunConfiguration"},
                {"org.openkaryon.karyoforge", "org.openkaryon.karyoforge.notebook.editor.NotebookEditor"},
                {"org.openkaryon.karyoforge", "org.openkaryon.karyoforge.database.ui.DatabasesToolWindowFactory"},
                {"org.jetbrains.idea.maven", "org.jetbrains.idea.maven.project.MavenProjectsManager"},
                {"com.intellij.gradle", "org.jetbrains.plugins.gradle.settings.GradleSettings"},
                {"Git4Idea", "git4idea.GitVcs"}};
        var checks = java.util.Arrays.asList(targets);
        for (String[] target : checks) {
            var owner = PluginManagerCore.getPlugin(PluginId.getId(target[0]));
            var type = Class.forName(target[1], false, loader);
            if (owner == null || type.getClassLoader() != owner.getPluginClassLoader())
                throw new AssertionError(target[1]);
            try {
                Class.forName(target[1], false, PackagedLanguageMain.class.getClassLoader());
                throw new AssertionError("Plugin implementation leaked onto test bootstrap: " + target[1]);
            } catch (ClassNotFoundException expected) {
            }
            System.out.println("KARYOFORGE_LANGUAGE_OWNER " + target[0] + " "
                    + type.getResource("/" + target[1].replace('.', '/') + ".class"));
        }
        Class<?>[] classes = new Class<?>[args.length];
        for (int i = 0; i < args.length; i++) {
            classes[i] = Class.forName(args[i], true, loader);
            if (classes[i].getClassLoader() != loader)
                throw new AssertionError("Test class must belong to QA plugin");
        }
        var junit = new JUnitCore();
        junit.addListener(new RunListener() {
            private final java.util.Set<Description> failed = new java.util.HashSet<>();
            @Override
            public void testFailure(Failure failure) {
                failed.add(failure.getDescription());
            }
            @Override
            public void testFinished(Description test) {
                System.out.println("KARYOFORGE_TEST_" + (failed.contains(test) ? "FAIL " : "PASS ")
                        + test.getClassName() + "." + test.getMethodName());
            }
        });
        var result = junit.run(classes);
        for (var failure : result.getFailures()) System.out.println(failure.getTrace());
        System.out.printf("KARYOFORGE_ACCEPTANCE tests=%d failures=%d ignored=%d elapsed_ms=%d%n", result.getRunCount(),
                result.getFailureCount(), result.getIgnoreCount(), result.getRunTime());
        System.exit(result.wasSuccessful() ? 0 : 1);
    }
}
