package org.openkaryon.karyoforge.run;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.util.concurrency.AppExecutorUtil;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

public final class OwnedContainerEngineTest extends ScriptRunTestCase {
    public void testCommandOutputIsBoundedAndBothPipesAreDrained() throws Exception {
        var source = work().resolve("OwnedOutput.java");
        Files.writeString(source, """
                class OwnedOutput {
                    public static void main(String[] args) {
                        System.out.print("o".repeat(20000));
                        System.err.print("e".repeat(20000));
                        System.exit(7);
                    }
                }
                """);
        var result = AppExecutorUtil.getAppExecutorService().submit(() -> OwnedContainerEngine.INSTANCE.capture(
                new GeneralCommandLine(javaExecutable().toString(), source.toString()), System.nanoTime() + TimeUnit.SECONDS.toNanos(10)))
                .get(15, TimeUnit.SECONDS);
        assertEquals(7, result.getExitCode());
        assertFalse(result.getTimedOut());
        assertEquals("o".repeat(4096), result.getStdout());
        assertEquals("e".repeat(4096), result.getStderr());
        assertFalse(ProcessHandle.of(result.getPid()).map(ProcessHandle::isAlive).orElse(false));
    }

    public void testHangingOwnedCommandIsReapedWithinTheDeadline() throws Exception {
        var source = work().resolve("OwnedHang.java");
        Files.writeString(source, "class OwnedHang { public static void main(String[] args) throws Exception { Thread.sleep(60000); } }");
        var result = AppExecutorUtil.getAppExecutorService().submit(() -> OwnedContainerEngine.INSTANCE.capture(
                new GeneralCommandLine(javaExecutable().toString(), source.toString()), System.nanoTime() + TimeUnit.SECONDS.toNanos(7)))
                .get(12, TimeUnit.SECONDS);
        assertTrue(result.getTimedOut());
        assertFalse(ProcessHandle.of(result.getPid()).map(ProcessHandle::isAlive).orElse(false));
    }
}
