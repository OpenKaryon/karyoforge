package org.openkaryon.karyoforge.languages.python;

import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.jetbrains.python.packaging.pip.PipPackageManagerProvider;
import com.jetbrains.python.sdk.PythonSdkType;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import org.openkaryon.karyoforge.settings.EditorPreferences;

public final class InstalledPackageListingTest extends BasePlatformTestCase {
    private boolean previous;

    @Override protected void setUp() throws Exception {
        super.setUp();
        previous = EditorPreferences.getInstance().isPackageCatalogueDeferred();
        EditorPreferences.getInstance().setPackageCatalogueDeferred(true);
    }

    @Override protected void tearDown() throws Exception {
        try { EditorPreferences.getInstance().setPackageCatalogueDeferred(previous); }
        finally { super.tearDown(); }
    }

    public void testRealInstalledPackageListingStillUsesSelectedInterpreter() throws Exception {
        String path = System.getProperty("karyoforge.python.executable", "");
        assertTrue("Select -PpythonExecutable", java.nio.file.Files.isRegularFile(java.nio.file.Path.of(path)));
        PythonRuntimeFixture.allowInterpreter(getTestRootDisposable(), java.nio.file.Path.of(path));
        var sdk = ProjectJdkTable.getInstance().createSdk("Light pip real interpreter", PythonSdkType.getInstance());
        WriteAction.run(() -> {
            var modifier = sdk.getSdkModificator();
            modifier.setHomePath(path);
            modifier.setVersionString(PythonSdkType.getInstance().getVersionString(path));
            modifier.commitChanges();
            ProjectJdkTable.getInstance().addJdk(sdk, getTestRootDisposable());
        });
        var manager = new PipPackageManagerProvider().createPackageManagerForSdk(getProject(), sdk);
        var installed = PlatformTestUtil.waitForFuture(AppExecutorUtil.getAppExecutorService().submit(() ->
                BuildersKt.<java.util.List<? extends com.jetbrains.python.packaging.common.PythonPackage>>runBlocking(
                        EmptyCoroutineContext.INSTANCE, (scope, continuation) -> manager.listInstalledPackages(continuation))), 60_000);
        assertTrue("The actual interpreter includes pip", installed.stream().anyMatch(p -> p.getName().equals("pip")));
        assertNotNull(manager.getRepositoryManager());
    }
}
