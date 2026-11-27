package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.testFramework.PlatformTestUtil;

import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

public final class SnakemakeRuntimeIntegrationTest extends ScriptRunTestCase {
    public void testNativeRunExecutesAnOwnedWorkflowWithSnakemake() throws Exception {
        var directory = work();
        var workflow = Files.createDirectories(directory.resolve("owned workflow")).resolve("Snakefile");
        Files.writeString(workflow, """
                from pathlib import Path

                rule all:
                    output:
                        "run-result.txt"
                    run:
                        Path(output[0]).write_text(config["label"], encoding="utf-8")
                """);
        var type = ConfigurationTypeUtil.findConfigurationType(SnakemakeRunType.class);
        var manager = RunManager.getInstance(getProject());
        var run = (SnakemakeRunConfiguration) manager.createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        var options = run.getOptions();
        options.setCommand(System.getProperty("karyoforge.snakemake.command"));
        options.setScript("owned workflow/Snakefile");
        options.setWorkingDirectory(directory.toString());
        options.setArguments("--cores 1 --config \"label=two words\"");
        options.setEnvironment(new LinkedHashMap<>(Map.of("GIT_PYTHON_REFRESH", "quiet")));

        try (var execution = launch(run)) {
            PlatformTestUtil.waitWithEventsDispatching("The owned Snakemake workflow terminates",
                    execution.process()::isProcessTerminated, 110);
            var output = execution.capture().getOutput();
            var transcript = output.getStdout() + output.getStderr();
            assertEquals(transcript, 0, execution.process().getExitCode().intValue());
            assertEquals("two words", Files.readString(directory.resolve("run-result.txt")));
        }
    }
}
