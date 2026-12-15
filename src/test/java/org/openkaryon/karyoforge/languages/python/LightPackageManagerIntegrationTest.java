package org.openkaryon.karyoforge.languages.python;

import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.jetbrains.python.packaging.pip.PypiPackageCache;
import com.jetbrains.python.packaging.pip.PipPackageManagerProvider;
import com.jetbrains.python.sdk.PythonSdkType;
import kotlin.Unit;
import kotlinx.coroutines.BuildersKt;
import java.nio.file.Files;
import kotlin.coroutines.EmptyCoroutineContext;
import org.openkaryon.karyoforge.settings.EditorPreferences;

public final class LightPackageManagerIntegrationTest extends BasePlatformTestCase {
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

    public void testNativePipDefersCatalogueUntilOptIn() throws Exception {
        var sdk = ProjectJdkTable.getInstance().createSdk("Light pip test", PythonSdkType.getInstance());
        var manager = new PipPackageManagerProvider().createPackageManagerForSdk(getProject(), sdk);
        var repository = manager.getRepositoryManager();
        var cache = new PypiPackageCache();
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), PypiPackageCache.class,
                cache, getTestRootDisposable());
        // A fresh cache in the isolated test system directory removes any need for network IO.
        var file = cache.getFilePath();
        Files.createDirectories(file.getParent());
        var original = Files.exists(file) ? Files.readAllBytes(file) : null;
        var modified = original == null ? null : Files.getLastModifiedTime(file);
        try {
            Files.writeString(file, "[\"karyoforge-fixture\"]");
            for (boolean defer : new boolean[]{true, false}) {
                EditorPreferences.getInstance().setPackageCatalogueDeferred(defer);
                PlatformTestUtil.waitForFuture(AppExecutorUtil.getAppExecutorService().submit(() ->
                        BuildersKt.<Unit>runBlocking(EmptyCoroutineContext.INSTANCE,
                                (scope, continuation) -> {
                                    try { return repository.initCaches(continuation); }
                                    catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
                                })), 10_000);
                assertEquals("Native pip automatic catalogue initialization", !defer,
                        cache.getPackages().contains("karyoforge-fixture"));
            }
        } finally {
            if (original == null) Files.deleteIfExists(file);
            else {
                Files.write(file, original);
                Files.setLastModifiedTime(file, modified);
            }
        }
    }
}
