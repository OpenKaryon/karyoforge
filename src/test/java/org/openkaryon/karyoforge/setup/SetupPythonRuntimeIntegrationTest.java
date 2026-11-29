package org.openkaryon.karyoforge.setup;

import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.jetbrains.python.sdk.PythonSdkUtil;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;

public final class SetupPythonRuntimeIntegrationTest extends BasePlatformTestCase {
    private static final LightProjectDescriptor descriptor = new LightProjectDescriptor() {};
    private List<Sdk> before;
    @Override protected LightProjectDescriptor getProjectDescriptor() {
        return descriptor;
    }
    @Override protected TempDirTestFixture createTempDirTestFixture() { return new TempDirTestFixtureImpl(); }
    @Override public void setUp() throws Exception { super.setUp(); before = List.of(ProjectJdkTable.getInstance().getAllJdks()); }
    @Override protected void tearDown() throws Exception {
        try { WriteAction.run(() -> { for (Sdk sdk : ProjectJdkTable.getInstance().getAllJdks()) if (!before.contains(sdk)) ProjectJdkTable.getInstance().removeJdk(sdk); }); }
        finally { super.tearDown(); }
    }
    private Path python() { String configured = System.getProperty("karyoforge.python.executable", ""); assertFalse("Supply -PpythonExecutable for actual setup acceptance", configured.isBlank()); return Path.of(configured).toAbsolutePath().normalize(); }
    public void testActualInterpreterProbeAndNativeAssignmentReuseTheSameSdk() {
        var probe = SetupPython.probe(python(), () -> {}); assertNotNull(probe); assertTrue(probe.version().matches("3\\.\\d+\\.\\d+"));
        var state = new ProjectAssessment.ModuleState(getModule(), ModuleRootManager.getInstance(getModule()).getSdk());
        ProjectSetupApplier.apply(getProject(), List.of(new ProjectSetupApplier.PythonChoice(python(), List.of(state))));
        var assigned = PythonSdkUtil.findPythonSdk(getModule()); assertNotNull(assigned); assertEquals(python(), Path.of(assigned.getHomePath()).toAbsolutePath().normalize());
        var current = new ProjectAssessment.ModuleState(getModule(), ModuleRootManager.getInstance(getModule()).getSdk());
        ProjectSetupApplier.apply(getProject(), List.of(new ProjectSetupApplier.PythonChoice(python(), List.of(current))));
        assertSame(assigned, PythonSdkUtil.findPythonSdk(getModule()));
    }
    public void testCancellationTerminatesOnlyTheProbeProcessCreatedByThisRequest() throws Exception {
        Path marker = myFixture.getTempDirFixture().findOrCreateDir("probe cancellation").toNioPath().resolve("owned-pid.txt"); var checks = new AtomicInteger();
        String code = "import os,time;from pathlib import Path;Path(" + quote(marker) + ").write_text(str(os.getpid()));time.sleep(30)";
        try { SetupPython.capture(python(), List.of("-I", "-c", code), () -> { if (Files.exists(marker) && checks.incrementAndGet() > 0) throw new CancellationException("cancel owned probe"); }); fail(); }
        catch (CancellationException expected) { assertEquals("cancel owned probe", expected.getMessage()); }
        assertStopped(marker);
    }
    public void testEightSecondDeadlineStopsAnOwnedSlowProbe() throws Exception {
        Path marker = myFixture.getTempDirFixture().findOrCreateDir("probe deadline").toNioPath().resolve("owned-pid.txt");
        String code = "import os,time;from pathlib import Path;Path(" + quote(marker) + ").write_text(str(os.getpid()));time.sleep(30)";
        assertNull(SetupPython.capture(python(), List.of("-I", "-c", code), () -> {})); assertStopped(marker);
    }
    public void testExcessiveOutputIsRejectedInsteadOfRetainedInTheParent() {
        assertNull(SetupPython.capture(python(), List.of("-I", "-c", "import sys;sys.stdout.write('x'*10000000);sys.stdout.flush()"), () -> {}));
    }
    public void testIncompleteAnsiSequencesCannotBypassTheRawProbeOutputLimit() {
        assertNull(SetupPython.capture(python(), List.of("-I", "-c", "import sys;sys.stdout.write(chr(27)+'['+'0'*10000000);sys.stdout.flush()"), () -> {}));
    }
    private static String quote(Path path) { return "'" + path.toString().replace("\\", "\\\\").replace("'", "\\'") + "'"; }
    private void assertStopped(Path marker) throws Exception {
        assertTrue(Files.exists(marker)); long pid = Long.parseLong(Files.readString(marker)); long deadline = System.nanoTime() + 3_000_000_000L;
        while (ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false) && System.nanoTime() < deadline) Thread.sleep(20);
        assertFalse("Only the exact marker-owned child must be terminated", ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
    }
}
