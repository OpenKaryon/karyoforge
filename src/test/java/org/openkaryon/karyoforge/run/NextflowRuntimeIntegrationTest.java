package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.testFramework.PlatformTestUtil;

import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

public final class NextflowRuntimeIntegrationTest extends ScriptRunTestCase {
    public void testNativeRunExecutesAnOwnedWorkflowWithNextflow() throws Exception {
        var directory = work();
        var workflow = Files.createDirectories(directory.resolve("owned workflow")).resolve("main.nf");
        Files.writeString(workflow, """
                params {
                    label: String = 'default label'
                }

                workflow {
                    println("fixture label: " + params.label)
                }
                """);
        var type = ConfigurationTypeUtil.findConfigurationType(NextflowRunType.class);
        var manager = RunManager.getInstance(getProject());
        var run = (NextflowRunConfiguration) manager.createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        var options = run.getOptions();
        options.setCommand(System.getProperty("karyoforge.nextflow.command"));
        options.setScript("owned workflow/main.nf");
        options.setWorkingDirectory(directory.toString());
        options.setArguments("--label \"two words\"");
        options.setEnvironment(new LinkedHashMap<>(Map.of(
                "NXF_HOME", directory.resolve("nextflow-home").toString(),
                "NXF_OFFLINE", "true",
                "NXF_ANSI_LOG", "false")));

        try (var execution = launch(run)) {
            PlatformTestUtil.waitWithEventsDispatching("The owned Nextflow workflow terminates",
                    execution.process()::isProcessTerminated, 110);
            var output = execution.capture().getOutput();
            var transcript = output.getStdout() + output.getStderr();
            assertEquals(transcript, 0, execution.process().getExitCode().intValue());
            assertTrue(transcript, output.getStdout().lines().anyMatch("fixture label: two words"::equals));
        }
    }
}
