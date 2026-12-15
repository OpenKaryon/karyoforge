package org.openkaryon.karyoforge.qa;

import com.intellij.execution.PsiLocation;
import com.intellij.execution.actions.ConfigurationContext;
import com.intellij.execution.actions.RunConfigurationProducer;
import com.intellij.execution.junit.JUnitConfiguration;
import com.intellij.execution.junit.TestInClassConfigurationProducer;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.CapturingProcessHandler;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.projectRoots.JavaSdk;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.roots.CompilerModuleExtension;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess;
import com.intellij.psi.PsiJavaFile;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.intellij.testIntegration.TestRunLineMarkerProvider;
import com.intellij.util.concurrency.AppExecutorUtil;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Uses bundled JUnit's registered method-context producer and native Run runner. */
public final class JavaTestPlayIntegrationTest extends BasePlatformTestCase {
    private static final LightProjectDescriptor DESCRIPTOR = new LightProjectDescriptor() {};
    @Override protected LightProjectDescriptor getProjectDescriptor() { return DESCRIPTOR; }
    @Override protected TempDirTestFixture createTempDirTestFixture() { return new TempDirTestFixtureImpl(); }

    public void testJavaJUnitGutterContextRunsOnlySelectedMethod() throws Exception {
        try (var physicalRoot = NativeTestPlaySupport.physicalSourceRoot(getModule(), getTestRootDisposable(), myFixture.getTempDirFixture())) {
            String jdkHome = System.getProperty("karyoforge.test.jdk.home", "");
            assertFalse("Select an owned real JDK using -PtestJdkHome", jdkHome.isBlank());
            Path javac = Path.of(jdkHome).resolve("bin").resolve(com.intellij.openapi.util.SystemInfo.isWindows ? "javac.exe" : "javac");
            assertTrue("The selected real JDK must provide javac", Files.isRegularFile(javac));
            VfsRootAccess.allowRootAccess(getTestRootDisposable(), jdkHome);
            var sdk = JavaSdk.getInstance().createJdk("Java selected test " + getName(), jdkHome);
            WriteAction.run(() -> ProjectJdkTable.getInstance().addJdk(sdk, getTestRootDisposable()));
            ModuleRootModificationUtil.setModuleSdk(getModule(), sdk);
            try {
                Path junitJar = Path.of(PathManager.getJarPathForClass(junit.framework.TestCase.class));
                assertTrue("The selected module needs the actual JUnit fixture library", Files.isRegularFile(junitJar));
                VfsRootAccess.allowRootAccess(getTestRootDisposable(), junitJar.toString());
                PsiTestUtil.addLibrary(getTestRootDisposable(), getModule(), "selected-test-junit", junitJar.getParent().toString(), junitJar.getFileName().toString());
                var file = (PsiJavaFile) myFixture.addFileToProject("selected-source/SelectedContextTest.java", """
                        import junit.framework.TestCase;
                        import java.nio.file.Files;
                        import java.nio.file.Path;

                        public class SelectedContextTest extends TestCase {
                            public void testSelected() throws Exception {
                                Path folder = Path.of(System.getProperty("karyoforge.selectedTest.fixture"));
                                Files.writeString(folder.resolve("selected.pid"), Long.toString(ProcessHandle.current().pid()));
                                assertEquals(42, 40 + 2);
                            }

                            public void testNeighbour() throws Exception {
                                Path folder = Path.of(System.getProperty("karyoforge.selectedTest.fixture"));
                                Files.writeString(folder.resolve("neighbour.ran"), "unexpected");
                                fail("A method-context Run must never execute this neighbour");
                            }
                        }
                        """);
                Path folder = Path.of(file.getVirtualFile().getParent().getPath());
                NativeTestPlaySupport.assertPhysicalModuleFile(getModule(), file);
                assertSame("The physical fixture must belong to the configured Java module", getModule(), ModuleUtilCore.findModuleForPsiElement(file));
                Path classes = Files.createDirectories(folder.resolve("compiled"));
                Path emptySourcePath = Files.createDirectories(folder.resolve("empty-sourcepath"));
                // Compile the physical fixture, then let the unchanged native runner choose the method.
                var command = new GeneralCommandLine(javac.toString(), "-encoding", "UTF-8", "-proc:none", "-implicit:none",
                        "-sourcepath", emptySourcePath.toString(), "-classpath", junitJar.toString(), "-d", classes.toString(), file.getVirtualFile().getPath())
                        .withWorkDirectory(folder.toFile())
                        .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE)
                        .withEnvironment(NativeTestPlaySupport.childEnvironment());
                var compilation = PlatformTestUtil.waitForFuture(AppExecutorUtil.getAppExecutorService().submit(() ->
                        new CapturingProcessHandler(command).runProcess(30_000)), 40_000);
                assertFalse("The owned fixture compiler must finish", compilation.isTimeout());
                assertEquals("The owned fixture must compile using the explicit real JDK", 0, compilation.getExitCode());
                assertFalse("A compiler internal exception cannot count as compilation success",
                        (compilation.getStdout() + compilation.getStderr()).contains("An exception has occurred in the compiler"));
                assertTrue("The explicit compiler must produce the actual runnable class", Files.isRegularFile(classes.resolve("SelectedContextTest.class")));
                assertNotNull("Compiled output must be visible to native VFS classpath resolution", LocalFileSystem.getInstance().refreshAndFindFileByIoFile(classes.resolve("SelectedContextTest.class").toFile()));
                PsiTestUtil.setCompilerOutputPath(getModule(), com.intellij.openapi.vfs.VfsUtilCore.pathToUrl(classes.toString()), false);
                PsiTestUtil.setCompilerOutputPath(getModule(), com.intellij.openapi.vfs.VfsUtilCore.pathToUrl(classes.toString()), true);
                assertNotNull("The real module test output must resolve in VFS", CompilerModuleExtension.getInstance(getModule()).getCompilerOutputPathForTests());
                var selected = file.getClasses()[0].findMethodsByName("testSelected", false)[0];
                var identifier = selected.getNameIdentifier();
                assertNotNull(identifier);
                NativeTestPlaySupport.assertRegisteredRunMarker(identifier, TestRunLineMarkerProvider.class);
                var producer = RunConfigurationProducer.getProducers(getProject()).stream()
                        .filter(TestInClassConfigurationProducer.class::isInstance).map(TestInClassConfigurationProducer.class::cast)
                        .findFirst().orElse(null);
                assertNotNull("The bundled JUnit module must register its native context producer", producer);
                var context = ConfigurationContext.createEmptyContextForLocation(new PsiLocation<>(getProject(), getModule(), identifier));
                var fromContext = producer.createConfigurationFromContext(context);
                assertNotNull("A test method identifier must produce a native JUnit configuration", fromContext);
                assertTrue(fromContext.isProducedBy(TestInClassConfigurationProducer.class));
                var configuration = (JUnitConfiguration) fromContext.getConfiguration();
                assertSame("The native JUnit configuration must select the fixture module", getModule(), configuration.getConfigurationModule().getModule());
                assertEquals(JUnitConfiguration.TEST_METHOD, configuration.getTestType());
                assertEquals("testSelected", configuration.getPersistentData().METHOD_NAME);
                configuration.setPassParentEnvs(false);
                configuration.setEnvs(NativeTestPlaySupport.childEnvironment());
                configuration.setWorkingDirectory(folder.toString());
                configuration.setBeforeRunTasks(List.of());
                configuration.setVMParameters("-Dkaryoforge.selectedTest.fixture=\"" + folder.toString().replace('\\', '/') + "\"");
                var output = NativeTestPlaySupport.execute(getProject(), getTestRootDisposable(), configuration);
                NativeTestPlaySupport.assertOnlySelectedTestRan(output, "testSelected", "testNeighbour",
                        folder.resolve("selected.pid"), folder.resolve("neighbour.ran"));
            } finally {
                ModuleRootModificationUtil.setModuleSdk(getModule(), null);
            }
        }
    }
}
