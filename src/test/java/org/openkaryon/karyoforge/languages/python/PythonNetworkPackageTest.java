package org.openkaryon.karyoforge.languages.python;

import com.intellij.execution.process.CapturingProcessHandler;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.jetbrains.python.sdk.PythonSdkUpdater;
import com.jetbrains.python.sdk.PythonSdkUtil;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Explicit opt-in. Only an owned, empty virtual environment receives PyPI packages. */
public final class PythonNetworkPackageTest extends PythonRuntimeFixture {
    public void testInstallUpgradeAndRemoveInFreshEnvironment() throws Exception {
        Path root = Path.of(sourceRoot.getPath());
        var lifetime = getTestRootDisposable();
        var indicator = new EmptyProgressIndicator();
        var executor = AppExecutorUtil.getAppExecutorService();
        Path executable = PlatformTestUtil.waitForFuture(executor.submit(() ->
                VirtualEnvironmentCreation.create(getProject(), lifetime, Path.of(interpreter.getHomePath()),
                        root.resolve("package environment"), indicator)), 90_000);
        PythonSdkUpdater.setEnabledInTests(true);
        try {
            var sdk = ExistingPythonEnvironments.prepare(executable);
            assertNotNull(sdk);
            Disposer.register(getTestRootDisposable(), () -> WriteAction.run(() -> ProjectJdkTable.getInstance().removeJdk(sdk)));
            PythonInterpreters.assign(getModule(), sdk);
        } finally {
            PythonSdkUpdater.setEnabledInTests(false);
        }
        var environment = PythonDependencyOperations.selected(getModule());
        assertEquals(executable, environment.python());
        var requirements = root.resolve("network requirements.txt");
        for (String pin : List.of(
                "24.2 --hash=sha256:09abb1bccd265c01f4a3aa3f7a7db064b36514d2cba19a2f694fe6150451a759",
                "25.0 --hash=sha256:29572ef2b1f17581046b3a2227d5c611fb25ec70ca1ba8554b24b0e69331a484")) {
            String version = pin.split(" ")[0];
            Files.writeString(requirements, "--index-url https://pypi.org/simple\n--only-binary :all:\n"
                    + "--require-hashes\npackaging==" + pin + "\n");
            PlatformTestUtil.waitForFuture(executor.submit(() -> {
                var args = new java.util.ArrayList<>(PythonDependencyOperations.requirementsArguments(requirements));
                args.add("--no-cache-dir");
                PythonDependencyOperations.run(getProject(), lifetime, environment, root, args, "PyPI acceptance", indicator);
                return true;
            }), 120_000);
            assertSame(environment.sdk(), PythonSdkUtil.findPythonSdk(getModule()));
            assertTrue(environment.packages().getPackages().stream()
                    .anyMatch(p -> "packaging".equals(p.getName()) && version.equals(p.getVersion())));
            var probe = PythonEnvironmentProcess.command(executable, root, List.of("-I", "-c",
                    "import packaging,sys,pathlib; assert pathlib.Path(packaging.__file__).is_relative_to(sys.prefix); print(packaging.__version__)"));
            var result = PlatformTestUtil.waitForFuture(executor.submit(() ->
                    new CapturingProcessHandler(probe).runProcess(15_000)), 20_000);
            assertEquals(result.getStderr(), 0, result.getExitCode());
            assertEquals(version, result.getStdout().trim());
        }
        PlatformTestUtil.waitForFuture(executor.submit(() -> {
            PythonDependencyOperations.run(getProject(), lifetime, environment, root,
                    new PackageDialog.Change(false, "packaging").arguments(), "PyPI removal", indicator);
            return true;
        }), 45_000);
        assertFalse(environment.packages().getPackages().stream().anyMatch(p -> "packaging".equals(p.getName())));
    }
}
