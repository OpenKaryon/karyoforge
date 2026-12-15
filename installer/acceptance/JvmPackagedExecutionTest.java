package org.openkaryon.karyoforge.qa;

import com.intellij.execution.application.ApplicationConfiguration;
import com.intellij.execution.application.ApplicationConfigurationType;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.execution.executors.DefaultDebugExecutor;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.execution.runners.ProgramRunner;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.projectRoots.JavaSdk;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.execution.process.CapturingProcessHandler;
import com.intellij.xdebugger.XDebuggerManager;
import com.intellij.xdebugger.XDebuggerUtil;
import com.intellij.debugger.ui.breakpoints.JavaLineBreakpointType;
import org.jetbrains.kotlin.idea.debugger.breakpoints.KotlinLineBreakpointType;
import org.jetbrains.kotlin.idea.run.KotlinRunConfiguration;
import org.jetbrains.kotlin.idea.run.KotlinRunConfigurationType;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Real bundled compiler + native Run/Debug. Compiler helpers are not a substitute for Gradle/Maven project import. */
public final class JvmPackagedExecutionTest extends BasePlatformTestCase {
    private static final LightProjectDescriptor DESCRIPTOR = new LightProjectDescriptor() {};
    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return DESCRIPTOR;
    }
    @Override
    protected TempDirTestFixture createTempDirTestFixture() {
        return new TempDirTestFixtureImpl();
    }
    public void testJavaApplicationNativeRun() throws Exception {
        exercise(false, false);
    }
    public void testJavaDebuggerStopsAtSourceAndResumes() throws Exception {
        exercise(false, true);
    }
    public void testKotlinApplicationNativeRun() throws Exception {
        exercise(true, false);
    }
    public void testKotlinDebuggerStopsAtSourceAndResumes() throws Exception {
        exercise(true, true);
    }
    public void testJavaCompletionAndNavigation() throws Exception {
        insight(false);
    }
    public void testKotlinCompletionAndNavigation() throws Exception {
        insight(true);
    }
    public void testKotlinSelectedJUnitMethodUsesNativeRunner() throws Exception {
        exercise(true, false, true);
    }
    private void insight(boolean kotlin) throws Exception {
        try (var physical = NativeTestPlaySupport.physicalSourceRoot(
                     getModule(), getTestRootDisposable(), myFixture.getTempDirFixture())) {
            Path jdk = Path.of(System.getProperty("karyoforge.test.jdk.home"));
            VfsRootAccess.allowRootAccess(getTestRootDisposable(), jdk.toString());
            var sdk = JavaSdk.getInstance().createJdk("Packaged insight " + getName(), jdk.toString());
            WriteAction.run(() -> ProjectJdkTable.getInstance().addJdk(sdk, getTestRootDisposable()));
            ModuleRootModificationUtil.setModuleSdk(getModule(), sdk);
            try {
                String before = kotlin ? "fun calculateScientificValue(): Int = 42\nfun useValue() { calcu<caret> }\n"
                                       : "class JavaInsight { int calculateScientificValue() { return 42; } void "
                                         + "useValue() { calcu<caret> } }\n";
                configurePhysical(kotlin ? "KotlinInsight.kt" : "JavaInsight.java", before);
                var variants = myFixture.completeBasic();
                assertTrue("Native completion must offer the declared scientific function",
                        variants == null
                                ? myFixture.getFile().getText().contains("useValue() { calculateScientificValue(")
                                : java.util.Arrays.stream(variants).anyMatch(
                                          v -> v.getLookupString().equals("calculateScientificValue")));
                configurePhysical(kotlin ? "KotlinNavigate.kt" : "JavaNavigate.java",
                        kotlin ? "fun navigateScientificValue(): Int = 42\nfun navigateValue() { "
                                 + "navigateScientific<caret>Value() }\n"
                               : "class JavaNavigate { int calculateScientificValue() { return 42; } void useValue() { "
                                 + "calculateScientific<caret>Value(); } }\n");
                var reference = myFixture.getReferenceAtCaretPosition();
                assertNotNull(reference);
                var declaration = reference.resolve();
                assertNotNull("Native navigation must resolve the declared function", declaration);
                if (kotlin)
                    assertInstanceOf(declaration, org.jetbrains.kotlin.psi.KtNamedFunction.class);
                else
                    assertInstanceOf(declaration, com.intellij.psi.PsiMethod.class);
            } finally {
                ModuleRootModificationUtil.setModuleSdk(getModule(), null);
            }
        }
    }
    private void configurePhysical(String name, String source) {
        int caret = source.indexOf("<caret>");
        assertTrue(caret >= 0);
        var file = myFixture.addFileToProject("selected-source/" + name, source.replace("<caret>", ""));
        NativeTestPlaySupport.assertPhysicalModuleFile(getModule(), file);
        myFixture.configureFromExistingVirtualFile(file.getVirtualFile());
        myFixture.getEditor().getCaretModel().moveToOffset(caret);
    }
    private void exercise(boolean kotlin, boolean debug) throws Exception {
        exercise(kotlin, debug, false);
    }
    private void exercise(boolean kotlin, boolean debug, boolean junit) throws Exception {
        try (var physical = NativeTestPlaySupport.physicalSourceRoot(
                     getModule(), getTestRootDisposable(), myFixture.getTempDirFixture())) {
            Path jdk = Path.of(System.getProperty("karyoforge.test.jdk.home"));
            VfsRootAccess.allowRootAccess(getTestRootDisposable(), jdk.toString());
            var sdk = JavaSdk.getInstance().createJdk("Packaged JVM " + getName(), jdk.toString());
            WriteAction.run(() -> ProjectJdkTable.getInstance().addJdk(sdk, getTestRootDisposable()));
            ModuleRootModificationUtil.setModuleSdk(getModule(), sdk);
            try {
                PsiFile file = myFixture.addFileToProject(junit ? "selected-source/KotlinSelectedTest.kt"
                                : kotlin                        ? "selected-source/KotlinSmoke.kt"
                                                                : "selected-source/JavaSmoke.java",
                        junit ? """
                        import junit.framework.TestCase
                        import java.nio.file.Files
                        import java.nio.file.Path
                        class KotlinSelectedTest : TestCase() {
                            fun testSelected() {
                                val folder = Path.of(System.getProperty("karyo.kotlin.selected.fixture"))
                                Files.writeString(folder.resolve("selected.pid"), ProcessHandle.current().pid().toString())
                                assertEquals(42, 40 + 2)
                            }
                            fun testNeighbour() {
                                val folder = Path.of(System.getProperty("karyo.kotlin.selected.fixture"))
                                Files.writeString(folder.resolve("neighbour.ran"), "unexpected")
                                fail("Neighbour must not be executed")
                            }
                        }
                        """
                                : kotlin ? """
                        fun main() {
                            var value = 40
                            value += 2
                            println("packaged-jvm-" + value)
                        }
                        """
                                         : """
                        public class JavaSmoke {
                            public static void main(String[] args) {
                                int value = 40;
                                value += 2;
                                System.out.println("packaged-jvm-" + value);
                            }
                        }
                        """);
                NativeTestPlaySupport.assertPhysicalModuleFile(getModule(), file);
                Path folder = Path.of(file.getVirtualFile().getParent().getPath());
                Path output = Files.createDirectories(folder.resolve("compiled"));
                var args = new ArrayList<String>();
                Path junitJar = Path.of(PathManager.getJarPathForClass(junit.framework.TestCase.class));
                if (kotlin) {
                    Path lib = Path.of(PathManager.getHomePath()).resolve("plugins/Kotlin/kotlinc.ide/lib");
                    assertTrue(Files.isRegularFile(lib.resolve("kotlin-compiler.jar")));
                    VfsRootAccess.allowRootAccess(getTestRootDisposable(), lib.toString());
                    PsiTestUtil.addLibrary(getTestRootDisposable(), getModule(), "packaged-kotlin-stdlib",
                            lib.toString(), "kotlin-stdlib.jar");
                    if (junit) {
                        VfsRootAccess.allowRootAccess(getTestRootDisposable(), junitJar.toString());
                        PsiTestUtil.addLibrary(getTestRootDisposable(), getModule(), "selected-kotlin-junit",
                                junitJar.getParent().toString(), junitJar.getFileName().toString());
                    }
                    args.add(jdk.resolve("bin").resolve(SystemInfo.isWindows ? "java.exe" : "java").toString());
                    args.addAll(List.of("-cp",
                            lib.resolve("kotlin-compiler.jar") + File.pathSeparator + lib.resolve("kotlin-stdlib.jar")
                                    + File.pathSeparator + lib.resolve("kotlinx-coroutines-core-jvm.jar")
                                    + File.pathSeparator + lib.resolve("kotlin-reflect.jar"),
                            "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "-no-stdlib", "-no-reflect", "-classpath",
                            lib.resolve("kotlin-stdlib.jar") + (junit ? File.pathSeparator + junitJar : ""),
                            "-jdk-home", jdk.toString(), "-jvm-target", "21", "-d", output.toString(),
                            file.getVirtualFile().getPath()));
                } else
                    args.addAll(
                            List.of(jdk.resolve("bin").resolve(SystemInfo.isWindows ? "javac.exe" : "javac").toString(),
                                    "-g", "-proc:none", "-d", output.toString(), file.getVirtualFile().getPath()));
                var command = new GeneralCommandLine(args)
                                      .withWorkDirectory(folder.toFile())
                                      .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE)
                                      .withEnvironment(NativeTestPlaySupport.childEnvironment());
                var compilation = PlatformTestUtil.waitForFuture(
                        AppExecutorUtil.getAppExecutorService().submit(
                                () -> new CapturingProcessHandler(command).runProcess(45_000)),
                        50_000);
                assertFalse("Compiler must finish", compilation.isTimeout());
                assertEquals("Bundled compiler: " + compilation.getStderr(), 0, compilation.getExitCode());
                String main = junit ? "KotlinSelectedTest" : kotlin ? "KotlinSmokeKt" : "JavaSmoke";
                assertTrue(Files.isRegularFile(output.resolve(main + ".class")));
                assertNotNull(
                        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(output.resolve(main + ".class")));
                PsiTestUtil.setCompilerOutputPath(
                        getModule(), com.intellij.openapi.vfs.VfsUtilCore.pathToUrl(output.toString()), false);
                PsiTestUtil.setCompilerOutputPath(
                        getModule(), com.intellij.openapi.vfs.VfsUtilCore.pathToUrl(output.toString()), true);
                RunConfiguration configuration;
                if (junit) {
                    var run = (com.intellij.execution.junit.JUnitConfiguration)
                                      com.intellij.execution.junit.JUnitConfigurationType.getInstance()
                                              .getFactory()
                                              .createTemplateConfiguration(getProject());
                    run.setModule(getModule());
                    run.getPersistentData().MAIN_CLASS_NAME = main;
                    run.getPersistentData().METHOD_NAME = "testSelected";
                    run.getPersistentData().TEST_OBJECT = com.intellij.execution.junit.JUnitConfiguration.TEST_METHOD;
                    run.setWorkingDirectory(folder.toString());
                    run.setPassParentEnvs(false);
                    run.setEnvs(NativeTestPlaySupport.childEnvironment());
                    run.setVMParameters(
                            "-Dkaryo.kotlin.selected.fixture=\"" + folder.toString().replace('\\', '/') + "\"");
                    configuration = run;
                } else if (kotlin) {
                    var type = ConfigurationTypeUtil.findConfigurationType(KotlinRunConfigurationType.class);
                    var run = (KotlinRunConfiguration) type.getConfigurationFactories()[0].createTemplateConfiguration(
                            getProject());
                    run.setModule(getModule());
                    run.setRunClass(main);
                    run.setWorkingDirectory(folder.toString());
                    run.setPassParentEnvs(false);
                    run.setEnvs(NativeTestPlaySupport.childEnvironment());
                    configuration = run;
                } else {
                    var run = (ApplicationConfiguration) ApplicationConfigurationType.getInstance()
                                      .getConfigurationFactories()[0]
                                      .createTemplateConfiguration(getProject());
                    run.setModule(getModule());
                    run.setMainClassName(main);
                    run.setWorkingDirectory(folder.toString());
                    run.setPassParentEnvs(false);
                    run.setEnvs(NativeTestPlaySupport.childEnvironment());
                    configuration = run;
                }
                configuration.setBeforeRunTasks(List.of());
                if (junit)
                    NativeTestPlaySupport.assertOnlySelectedTestRan(
                            NativeTestPlaySupport.execute(getProject(), getTestRootDisposable(), configuration),
                            "testSelected", "testNeighbour", folder.resolve("selected.pid"),
                            folder.resolve("neighbour.ran"));
                else if (debug)
                    debug(configuration, file, kotlin ? 3 : 4, kotlin);
                else
                    assertTrue(NativeTestPlaySupport.execute(getProject(), getTestRootDisposable(), configuration)
                                    .getStdout()
                                    .contains("packaged-jvm-42"));
            } finally {
                ModuleRootModificationUtil.setModuleSdk(getModule(), null);
            }
        }
    }
    private void debug(RunConfiguration configuration, PsiFile file, int line, boolean kotlin) throws Exception {
        var debugger = XDebuggerManager.getInstance(getProject());
        JavaLineBreakpointType type = kotlin
                ? XDebuggerUtil.getInstance().findBreakpointType(KotlinLineBreakpointType.class)
                : XDebuggerUtil.getInstance().findBreakpointType(JavaLineBreakpointType.class);
        assertNotNull(type);
        var breakpoint = WriteAction.compute(
                ()
                        -> debugger.getBreakpointManager().addLineBreakpoint(type, file.getVirtualFile().getUrl(), line,
                                type.createBreakpointProperties(file.getVirtualFile(), line)));
        var executor = DefaultDebugExecutor.getDebugExecutorInstance();
        var environment = ExecutionEnvironmentBuilder.create(executor, configuration).build();
        var runner = ProgramRunner.getRunner(executor.getId(), configuration);
        assertNotNull(runner);
        var descriptor = new AtomicReference<com.intellij.execution.ui.RunContentDescriptor>();
        environment.setCallback(descriptor::set);
        try {
            runner.execute(environment);
            PlatformTestUtil.waitWithEventsDispatching(
                    "Native JVM debugger must create a descriptor", () -> descriptor.get() != null, 35);
            var handler = descriptor.get().getProcessHandler();
            assertNotNull(handler);
            PlatformTestUtil.waitWithEventsDispatching("Native JVM debugger must pause at source breakpoint",
                    ()
                            -> java.util.Arrays.stream(debugger.getDebugSessions())
                                    .anyMatch(s -> s.isPaused() && s.getDebugProcess().getProcessHandler() == handler),
                    45);
            var session = java.util.Arrays.stream(debugger.getDebugSessions())
                                  .filter(s -> s.isPaused() && s.getDebugProcess().getProcessHandler() == handler)
                                  .findFirst()
                                  .orElseThrow();
            assertNotNull(session.getCurrentPosition());
            assertEquals(line, session.getCurrentPosition().getLine());
            assertEquals(file.getVirtualFile(), session.getCurrentPosition().getFile());
            session.resume();
            PlatformTestUtil.waitWithEventsDispatching(
                    "Native JVM debug child must finish", handler::isProcessTerminated, 30);
            assertEquals(Integer.valueOf(0), handler.getExitCode());
        } finally {
            WriteAction.run(() -> debugger.getBreakpointManager().removeBreakpoint(breakpoint));
            if (descriptor.get() != null) {
                var handler = descriptor.get().getProcessHandler();
                if (handler != null && !handler.isProcessTerminated()) {
                    handler.destroyProcess();
                    PlatformTestUtil.waitWithEventsDispatching(
                            "Stop owned debug child", handler::isProcessTerminated, 15);
                }
                var console = descriptor.get().getExecutionConsole();
                com.intellij.execution.ui.RunContentManager.getInstance(getProject())
                        .removeRunContent(executor, descriptor.get());
                Disposer.dispose(descriptor.get());
                if (console != null)
                    Disposer.dispose(console);
            }
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        }
    }
}
