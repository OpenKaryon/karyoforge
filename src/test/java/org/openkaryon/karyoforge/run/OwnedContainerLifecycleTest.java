package org.openkaryon.karyoforge.run;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.CapturingProcessAdapter;
import com.intellij.testFramework.PlatformTestUtil;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class OwnedContainerLifecycleTest extends ScriptRunTestCase {
    public void testTransientRemovalFailureStillConfirmsAbsence() throws Exception {
        try (var fixture = new Fixture("transient")) {
            fixture.stop();
            fixture.await();
            assertFalse(fixture.capture.getOutput().getStderr(), fixture.cleanup().isCompletedExceptionally());
            assertFalse(Files.exists(fixture.directory.resolve("marker")));
            assertTrue(Files.readAllLines(fixture.directory.resolve("commands")).stream().filter(s -> s.equals("inspect")).count() >= 5);
            fixture.assertOwnedPidsExited();
        }
    }

    public void testFailedCleanupIsExceptionalAndRedacted() throws Exception {
        try (var fixture = new Fixture("fail")) {
            fixture.stop();
            fixture.await();
            assertTrue(fixture.cleanup().isCompletedExceptionally());
            assertTrue(Files.exists(fixture.directory.resolve("marker")));
            String diagnostic = fixture.capture.getOutput().getStderr();
            assertTrue(diagnostic, diagnostic.contains("Owned container cleanup failed"));
            assertFalse(diagnostic, diagnostic.contains("fixture-sensitive"));
            fixture.assertOwnedPidsExited();
        }
    }

    public void testForeignOwnershipPreventsStopAndRemoval() throws Exception {
        try (var fixture = new Fixture("foreign")) {
            fixture.stop();
            fixture.await();
            assertTrue(fixture.cleanup().isCompletedExceptionally());
            assertEquals("another-owner", Files.readString(fixture.directory.resolve("marker")));
            assertFalse(Files.readAllLines(fixture.directory.resolve("commands")).stream().anyMatch(s -> s.equals("rm") || s.equals("stop")));
            fixture.assertOwnedPidsExited();
        }
    }

    public void testHangingCleanupReapsOwnedPidsAndPreservesAnUnrelatedProcess() throws Exception {
        try (var fixture = new Fixture("hang")) {
            var unrelatedCommand = new ArrayList<>(fixture.engine);
            unrelatedCommand.add("unrelated");
            Process unrelated = new ProcessBuilder(unrelatedCommand).start();
            try {
                fixture.stop();
                long started = System.nanoTime();
                fixture.await();
                assertTrue(fixture.cleanup().isCompletedExceptionally());
                assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(35));
                assertTrue(unrelated.isAlive());
                fixture.assertOwnedPidsExited();
            } finally {
                unrelated.destroyForcibly();
                assertTrue(unrelated.waitFor(5, TimeUnit.SECONDS));
            }
        }
    }

    private final class Fixture implements AutoCloseable {
        final Path directory;
        final List<String> engine;
        final OwnedContainerProcessHandler handler;
        final CapturingProcessAdapter capture = new CapturingProcessAdapter();

        Fixture(String mode) throws Exception {
            directory = Files.createDirectories(work().resolve(mode));
            String worker = EngineWorker.class.getName();
            Path binary = directory.resolve(worker.replace('.', '/') + ".class");
            Files.createDirectories(binary.getParent());
            try (var stream = EngineWorker.class.getResourceAsStream("/" + worker.replace('.', '/') + ".class")) {
                assertNotNull(stream);
                Files.copy(stream, binary);
            }
            String owner = UUID.randomUUID().toString();
            String name = "karyoforge-" + owner;
            engine = List.of(javaExecutable().toString(), "-Xmx32m", "-cp", directory.toString(), worker,
                    mode, directory.toString(), owner, name);
            var command = new ArrayList<>(engine);
            command.add("run");
            handler = new OwnedContainerProcessHandler(new ScriptRunPlan(new GeneralCommandLine(command), engine, name, owner));
            handler.addProcessListener(capture);
            handler.startNotify();
            PlatformTestUtil.waitWithEventsDispatching("The controlled container CLI starts",
                    () -> capture.getOutput().getStdout().contains("owned ready"), 15);
        }

        java.util.concurrent.CompletableFuture<Void> cleanup() { return handler.getUserData(OwnedContainerProcessHandler.CONTAINER_CLEANUP); }

        void stop() {
            handler.destroyProcess();
            PlatformTestUtil.waitWithEventsDispatching("The controlled native CLI terminates", handler::isProcessTerminated, 20);
        }

        void await() {
            PlatformTestUtil.waitWithEventsDispatching("The owned container cleanup reaches a terminal result", () -> cleanup().isDone(), 35);
        }

        void assertOwnedPidsExited() throws Exception {
            for (String text : Files.readAllLines(directory.resolve("pids"))) {
                long pid = Long.parseLong(text);
                assertFalse("Owned engine PID is still alive: " + pid, ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
            }
        }

        @Override public void close() throws Exception {
            if (!handler.isProcessTerminated()) {
                handler.getProcess().destroyForcibly();
                PlatformTestUtil.waitWithEventsDispatching("The exact fixture process exits", handler::isProcessTerminated, 10);
            }
            if (!cleanup().isDone()) await();
        }
    }

    public static final class EngineWorker {
        public static void main(String[] args) throws Exception {
            String mode = args[0], owner = args[2], name = args[3], verb = args[4];
            Path root = Path.of(args[1]), marker = root.resolve("marker");
            if (verb.equals("unrelated")) { Thread.sleep(60000); return; }
            Files.writeString(root.resolve("pids"), ProcessHandle.current().pid() + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            Files.writeString(root.resolve("commands"), verb + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            switch (verb) {
                case "run" -> {
                    Files.writeString(marker, mode.equals("foreign") ? "another-owner" : owner);
                    System.out.println("owned ready");
                    System.out.flush();
                    Thread.sleep(60000);
                }
                case "inspect" -> {
                    if (mode.equals("hang")) { Thread.sleep(60000); return; }
                    if (Files.exists(marker)) System.out.println(Files.readString(marker));
                    else { System.err.println("Error: No such object: " + name); System.exit(1); }
                }
                case "stop" -> {
                    if (!args[args.length - 1].equals(name)) throw new AssertionError("Foreign Stop");
                }
                case "rm" -> {
                    if (!args[args.length - 1].equals(name)) throw new AssertionError("Foreign removal");
                    var countFile = root.resolve("removals");
                    int count = Files.exists(countFile) ? Integer.parseInt(Files.readString(countFile)) : 0;
                    Files.writeString(countFile, Integer.toString(count + 1));
                    if (mode.equals("fail") || (mode.equals("transient") && count == 0)) {
                        System.err.println("controlled failure token=fixture-sensitive");
                        System.exit(7);
                    }
                    Files.deleteIfExists(marker);
                }
                default -> throw new AssertionError("Unexpected controlled engine command");
            }
        }
    }
}
