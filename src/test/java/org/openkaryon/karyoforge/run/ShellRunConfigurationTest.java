package org.openkaryon.karyoforge.run;

import com.intellij.execution.ExecutionListener;
import com.intellij.execution.ExecutionManager;
import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.execution.configurations.RuntimeConfigurationError;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.process.CapturingProcessAdapter;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.execution.runners.ProgramRunner;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.intellij.util.execution.ParametersListUtil;
import org.jdom.Element;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

public final class ShellRunConfigurationTest extends BasePlatformTestCase {
    @Override
    protected TempDirTestFixture createTempDirTestFixture() {
        return new TempDirTestFixtureImpl();
    }

    public void testNativeConfigurationsRoundTripWithIndependentClones() throws Exception {
        var run = newRun();
        assertEquals("bash", run.getOptions().getCommand());
        assertEquals("pipeline.sh", run.getOptions().getScript());
        assertEquals("$PROJECT_DIR$", run.getOptions().getWorkingDirectory());
        assertNotNull(ProgramRunner.getRunner(DefaultRunExecutor.EXECUTOR_ID, run));
        assertNull(ProgramRunner.getRunner("Debug", run));

        var options = run.getOptions();
        options.setCommand("\"some executable\" --fixed");
        options.setScript(null);
        options.setArguments("\"two words\" \"\"");
        options.setWorkingDirectory(work().toString());
        options.setEnvironment(new LinkedHashMap<>(Map.of("PIPELINE_VALUE", "kept")));
        options.setInheritEnvironment(false);

        var saved = new Element("configuration");
        run.writeExternal(saved);
        var restored = newRun();
        restored.readExternal(saved);
        assertEquals(options, restored.getOptions());
        assertNull(restored.getOptions().getScript());
        assertFalse(restored.getOptions().getInheritEnvironment());

        var clone = (ShellRunConfiguration) restored.clone();
        clone.getOptions().getEnvironment().put("PIPELINE_VALUE", "clone");
        assertEquals("kept", restored.getOptions().getEnvironment().get("PIPELINE_VALUE"));
    }

    public void testValidatesScriptPathsAndCommandArguments() throws Exception {
        var run = newRun();
        var options = run.getOptions();
        options.setWorkingDirectory(work().toString());
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("pipeline.sh"));
        options.setScript(null);
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("explicit"));
        options.setCommand("bash --version");
        run.checkConfiguration();
        options.setEnvironment(new LinkedHashMap<>(Map.of("BAD=NAME", "value")));
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("variable name"));
        options.setWorkingDirectory(work().resolve("missing working directory").toString());
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("Working directory"));
    }

    public void testNativeRunnerReportsExitAndPreservesArgumentsEnvironmentAndDirectory() throws Exception {
        var run = newRun();
        var work = work();
        var scripts = Files.createDirectory(work.resolve("scripts with spaces"));
        Files.writeString(scripts.resolve("OwnedProbe.java"), """
                import java.nio.file.Path;
                import java.util.Arrays;

                class OwnedProbe {
                    public static void main(String[] args) throws InterruptedException {
                        Thread.sleep(350);
                        System.out.println(Arrays.toString(args));
                        System.out.println(System.getenv("PIPELINE_VALUE"));
                        System.out.println(Path.of("").toAbsolutePath());
                        System.err.println("owned pipeline stderr");
                        System.exit(7);
                    }
                }
                """);
        var options = run.getOptions();
        options.setCommand(ParametersListUtil.join(List.of(javaExecutable().toString(), "-Dfixture.selected=true")));
        options.setScript("scripts with spaces/OwnedProbe.java");
        options.setArguments("\"two words\" \"literal;$()\" \"\"");
        options.setWorkingDirectory(work.toString());
        options.setEnvironment(new LinkedHashMap<>(Map.of("PIPELINE_VALUE", "selected explicitly")));
        options.setInheritEnvironment(false);

        run.checkConfiguration();
        try (var execution = launch(run)) {
            PlatformTestUtil.waitWithEventsDispatching("The native Run process terminates",
                    execution.process()::isProcessTerminated, 30);
            assertEquals(7, execution.process().getExitCode().intValue());
            var output = execution.capture().getOutput();
            assertEquals(List.of("[two words, literal;$(), ]", "selected explicitly", work.toString()),
                    output.getStdout().lines().toList());
            assertTrue(output.getStderr(), output.getStderr().contains("owned pipeline stderr"));
        }
    }

    public void testNativeStopTerminatesTheOwnedPipeline() throws Exception {
        var run = newRun();
        var work = work();
        Files.writeString(work.resolve("WaitForStop.java"), """
                import java.nio.file.Path;

                class WaitForStop {
                    public static void main(String[] args) throws Exception {
                        if (args.length == 0) {
                            var java = ProcessHandle.current().info().command().orElseThrow();
                            var script = Path.of("WaitForStop.java").toAbsolutePath().toString();
                            var child = new ProcessBuilder(java, script, "child").start();
                            System.out.println("owned child pid=" + child.pid());
                        }
                        Thread.sleep(120_000);
                    }
                }
                """);
        var options = run.getOptions();
        options.setCommand(ParametersListUtil.join(List.of(javaExecutable().toString())));
        options.setScript("WaitForStop.java");
        options.setWorkingDirectory(work.toString());
        try (var execution = launch(run)) {
            String marker = "owned child pid=";
            PlatformTestUtil.waitWithEventsDispatching("The owned pipeline publishes its child process",
                    () -> execution.capture().getOutput().getStdout().contains(marker), 25);
            long pid = execution.capture().getOutput().getStdout().lines()
                    .filter(line -> line.startsWith(marker))
                    .mapToLong(line -> Long.parseLong(line.substring(marker.length())))
                    .findFirst().orElseThrow();
            var child = ProcessHandle.of(pid).orElseThrow();
            var start = child.info().startInstant();
            assertTrue(child.isAlive());
            try {
                assertFalse(execution.process().isProcessTerminated());
                execution.process().destroyProcess();
                PlatformTestUtil.waitWithEventsDispatching("Stop terminates the pipeline",
                        execution.process()::isProcessTerminated, 20);
                PlatformTestUtil.waitWithEventsDispatching("Stop terminates the owned child",
                        () -> !child.isAlive(), 20);
            } finally {
                if (child.isAlive() && start.equals(child.info().startInstant())) child.destroyForcibly();
            }
        }
    }

    private ShellRunConfiguration newRun() {
        var type = ConfigurationTypeUtil.findConfigurationType(ShellRunType.class);
        var manager = RunManager.getInstance(getProject());
        return (ShellRunConfiguration) manager.createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
    }

    private Path work() {
        return Path.of(myFixture.getTempDirFixture().getTempDirPath()).toAbsolutePath().normalize();
    }

    private static Path javaExecutable() {
        return Path.of(System.getProperty("java.home"), "bin", SystemInfo.isWindows ? "java.exe" : "java");
    }

    private OwnedExecution launch(ShellRunConfiguration run) throws Exception {
        run.setBeforeRunTasks(List.of());
        var process = new AtomicReference<ProcessHandler>();
        var capture = new CapturingProcessAdapter();
        getProject().getMessageBus().connect(getTestRootDisposable()).subscribe(ExecutionManager.EXECUTION_TOPIC,
                new ExecutionListener() {
                    @Override
                    public void processStarted(String executorId, ExecutionEnvironment environment, ProcessHandler handler) {
                        if (environment.getRunProfile() == run) {
                            handler.addProcessListener(capture);
                            process.set(handler);
                        }
                    }
                });
        var environment = ExecutionEnvironmentBuilder.create(DefaultRunExecutor.getRunExecutorInstance(), run).build();
        environment.getRunner().execute(environment);
        PlatformTestUtil.waitWithEventsDispatching("The registered Shell runner publishes its process",
                () -> process.get() != null, 25);
        return new OwnedExecution(process.get(), capture);
    }

    private record OwnedExecution(ProcessHandler process, CapturingProcessAdapter capture) implements AutoCloseable {
        @Override
        public void close() {
            if (!process.isProcessTerminated()) process.destroyProcess();
        }
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            for (var descriptor : ExecutionManager.getInstance(getProject()).getContentManager().getAllDescriptors()) {
                var handler = descriptor.getProcessHandler();
                if (handler != null && !handler.isProcessTerminated()) handler.destroyProcess();
                Disposer.dispose(descriptor);
            }
        } finally {
            super.tearDown();
        }
    }
}
