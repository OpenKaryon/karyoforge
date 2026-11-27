package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.execution.configurations.RuntimeConfigurationError;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.runners.ProgramRunner;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.execution.ParametersListUtil;
import org.jdom.Element;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class SnakemakeRunConfigurationTest extends ScriptRunTestCase {
    public void testWorkflowDefaultsAndSettingsPersistence() throws Exception {
        var run = newRun();
        assertEquals("snakemake", run.getOptions().getCommand());
        assertEquals("Snakefile", run.getOptions().getScript());
        assertEquals("$PROJECT_DIR$", run.getOptions().getWorkingDirectory());
        assertEquals("--cores 1", run.getOptions().getArguments());
        assertNotNull(ProgramRunner.getRunner(DefaultRunExecutor.EXECUTOR_ID, run));
        assertNull(ProgramRunner.getRunner("Debug", run));

        run.getOptions().setWorkingDirectory(work().toString());
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("Snakefile"));
        run.getOptions().setScript(null);
        run.getOptions().setArguments("--cores 1");
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("workflow script"));

        var script = work().resolve("local.rules");
        Files.writeString(script, "rule all:");
        run.getOptions().setScript(script.getFileName().toString());
        run.checkConfiguration();
        var saved = new Element("configuration");
        run.writeExternal(saved);
        var restored = newRun();
        restored.readExternal(saved);
        assertEquals(run.getOptions(), restored.getOptions());
        restored.checkConfiguration();
    }

    public void testNativeRunnerPassesTheWorkflowAndLiteralArguments() throws Exception {
        Path directory = work();
        Path workflow = Files.createDirectories(directory.resolve("owned workflow")).resolve("Snakefile");
        Files.writeString(workflow, "rule all:");
        Path fixture = directory.resolve("SnakemakeArguments.java");
        Files.writeString(fixture, """
                class SnakemakeArguments {
                    public static void main(String[] args) throws Exception {
                        Thread.sleep(350);
                        for (String argument : args) {
                            System.out.println("argument=" + argument);
                        }
                    }
                }
                """);

        var run = newRun();
        var options = run.getOptions();
        options.setCommand(ParametersListUtil.join(List.of(javaExecutable().toString(), fixture.toString())));
        options.setScript("owned workflow/Snakefile");
        options.setWorkingDirectory(directory.toString());
        options.setArguments("--cores 1 --config \"label=two words\"");
        try (var execution = launch(run)) {
            PlatformTestUtil.waitWithEventsDispatching("The Snakemake command exits in the Run console",
                    execution.process()::isProcessTerminated, 30);
            assertEquals(0, execution.process().getExitCode().intValue());
            assertEquals(List.of("argument=--snakefile", "argument=" + workflow, "argument=--cores",
                    "argument=1", "argument=--config", "argument=label=two words"), execution.capture().getOutput().getStdout().lines().toList());
        }
    }

    private SnakemakeRunConfiguration newRun() {
        var type = ConfigurationTypeUtil.findConfigurationType(SnakemakeRunType.class);
        var manager = RunManager.getInstance(getProject());
        return (SnakemakeRunConfiguration) manager.createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
    }
}
