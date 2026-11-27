package org.openkaryon.karyoforge.run;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.concurrency.AppExecutorUtil;
import org.openkaryon.karyoforge.remote.RemoteRequestProcess;
import org.openkaryon.karyoforge.remote.SshRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class RemoteRequestProcessTest extends ScriptRunTestCase {
    public void testInputClosesAndBothOutputPipesAreDrainedWithBounds() throws Exception {
        Path source = work().resolve("OwnedRemoteOutput.java");
        Files.writeString(source, """
                class OwnedRemoteOutput {
                    public static void main(String[] args) throws Exception {
                        var input = System.in.readAllBytes();
                        if (!new String(input, java.nio.charset.StandardCharsets.UTF_8).equals("literal input\\n")) throw new AssertionError();
                        var block = new byte[3 * 1024 * 1024];
                        java.util.Arrays.fill(block, (byte)'x');
                        System.out.write(block);
                        System.err.write(block);
                        System.exit(7);
                    }
                }
                """);
        var result = capture(new SshRequest(new GeneralCommandLine(javaExecutable().toString()).withParameters(source.toString()), "literal input\n"), 12);
        assertEquals(7, result.exitCode());
        assertFalse(result.timedOut());
        assertTrue(result.inputComplete());
        assertEquals(3 * 1024 * 1024, result.stdout().bytes());
        assertEquals(2 * 1024 * 1024, result.stdout().data().length);
        assertEquals(3 * 1024 * 1024, result.stderr().bytes());
        assertTrue(result.stdout().truncated());
        assertTrue(result.stderr().truncated());
        assertFalse(ProcessHandle.of(result.pid()).map(ProcessHandle::isAlive).orElse(false));
    }

    public void testTimeoutReapsTheOwnedClientAndChildWhilePreservingAnIndependentProcess() throws Exception {
        Path source = work().resolve("OwnedRemoteWait.java");
        Files.writeString(source, """
                import java.nio.file.*;
                class OwnedRemoteWait {
                    public static void main(String[] args) throws Exception {
                        if (args.length == 0) {
                            var child = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(),
                                    Path.of("OwnedRemoteWait.java").toAbsolutePath().toString(), "child").start();
                            Files.writeString(Path.of("child.pid"), Long.toString(child.pid()));
                        }
                        Thread.sleep(120_000);
                    }
                }
                """);
        Process independent = new ProcessBuilder(javaExecutable().toString(), source.toString(), "independent").start();
        try {
            var result = capture(new SshRequest(new GeneralCommandLine(javaExecutable().toString()).withParameters(source.toString())
                    .withWorkDirectory(work().toFile()), ""), 6);
            assertTrue(result.toString(), result.timedOut());
            assertFalse(ProcessHandle.of(result.pid()).map(ProcessHandle::isAlive).orElse(false));
            long child = Long.parseLong(Files.readString(work().resolve("child.pid")));
            PlatformTestUtil.waitWithEventsDispatching("The owned control child exits",
                    () -> !ProcessHandle.of(child).map(ProcessHandle::isAlive).orElse(false), 5);
            assertTrue(independent.isAlive());
        } finally {
            independent.destroyForcibly();
            assertTrue(independent.waitFor(5, TimeUnit.SECONDS));
        }
    }

    private RemoteRequestProcess.Result capture(SshRequest request, int seconds) {
        return PlatformTestUtil.waitForFuture(AppExecutorUtil.getAppExecutorService().submit(
                () -> RemoteRequestProcess.capture(request, Duration.ofSeconds(seconds))), (seconds + 8) * 1000);
    }
}
