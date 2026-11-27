package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.execution.configurations.RuntimeConfigurationError;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.execution.ParametersListUtil;
import org.jdom.Element;

import java.nio.file.Files;
import java.util.List;

public final class RenvRunConfigurationTest extends ScriptRunTestCase {
    public void testProjectValidationAndSavedSettings() throws Exception {
        var run = newRun();
        var options = run.getOptions();
        options.setWorkingDirectory(work().toString());
        options.setEnvironmentKind("RENV");
        options.setScript(null);
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("R script"));
        Files.writeString(work().resolve("main.R"), "print(42)");
        options.setScript("main.R");
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("renv project"));
        options.setEnvironmentPrefix("owned renv project");
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("renv.lock"));
        var project = Files.createDirectories(work().resolve("owned renv project"));
        Files.writeString(project.resolve("renv.lock"), "{}");
        run.checkConfiguration();
        var xml = new Element("configuration");
        run.writeExternal(xml);
        var restored = newRun();
        restored.readExternal(xml);
        assertEquals(options, restored.getOptions());
        restored.checkConfiguration();
    }

    public void testRenvCannotBeSelectedForShellPipelines() throws Exception {
        var type = ConfigurationTypeUtil.findConfigurationType(ShellRunType.class);
        var run = (ShellRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        run.getOptions().setWorkingDirectory(work().toString());
        run.getOptions().setScript(null);
        run.getOptions().setArguments("--version");
        run.getOptions().setEnvironmentKind("RENV");
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("R script"));
    }

    public void testNativeRunnerPreservesPathsInTheRExpression() throws Exception {
        var prefix = Files.createDirectories(work().resolve("renv's project"));
        Files.writeString(prefix.resolve("renv.lock"), "{}");
        var script = work().resolve("quoted 'analysis.R");
        Files.writeString(script, "print(42)");
        var probe = work().resolve("RenvArguments.java");
        Files.writeString(probe, """
                class RenvArguments {
                    public static void main(String[] args) throws Exception {
                        Thread.sleep(300);
                        for (String arg : args) System.out.println("argument=" + arg);
                    }
                }
                """);
        var run = newRun();
        var options = run.getOptions();
        options.setCommand(ParametersListUtil.join(List.of(javaExecutable().toString(), probe.toString())));
        options.setWorkingDirectory(work().toString());
        options.setScript(script.getFileName().toString());
        options.setEnvironmentKind("RENV");
        options.setEnvironmentPrefix(prefix.getFileName().toString());
        options.setArguments("\"two words\" \"\"");
        var gson = new com.google.gson.Gson();
        String expression = "renv::load(project=" + gson.toJson(prefix.toString()) +
                ");source(" + gson.toJson(script.toString()) + ",chdir=FALSE)";
        try (var execution = launch(run)) {
            PlatformTestUtil.waitWithEventsDispatching("The renv argument fixture exits",
                    execution.process()::isProcessTerminated, 30);
            assertEquals(0, execution.process().getExitCode().intValue());
            assertEquals(List.of("argument=--vanilla", "argument=-e", "argument=" + expression,
                    "argument=two words", "argument="), execution.capture().getOutput().getStdout().lines().toList());
        }
    }

    private RScriptRunConfiguration newRun() {
        var type = ConfigurationTypeUtil.findConfigurationType(RScriptRunType.class);
        return (RScriptRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
    }
}
