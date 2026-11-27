package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.execution.configurations.RuntimeConfigurationError;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.execution.ParametersListUtil;
import org.jdom.Element;

import java.nio.file.Files;
import java.util.List;

public final class VenvRunConfigurationTest extends ScriptRunTestCase {
    public void testSavedVenvSelectionAndMissingMarkers() throws Exception {
        var type = ConfigurationTypeUtil.findConfigurationType(ShellRunType.class);
        var run = (ShellRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        var options = run.getOptions();
        options.setWorkingDirectory(work().toString());
        options.setScript(null);
        options.setCommand("python3.14");
        options.setArguments("--version");
        options.setEnvironmentKind("VENV");
        options.setEnvironmentPrefix("owned venv");
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("pyvenv.cfg"));
        var prefix = Files.createDirectories(work().resolve("owned venv"));
        Files.writeString(prefix.resolve("pyvenv.cfg"), "home = owned");
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("Scripts or bin"));
        Files.createDirectory(prefix.resolve("bin"));
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("Python interpreter"));
        Files.writeString(prefix.resolve("bin/python"), "owned interpreter fixture");
        run.checkConfiguration();
        var xml = new Element("configuration");
        run.writeExternal(xml);
        var restored = (ShellRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration("restored", type.getConfigurationFactories()[0]).getConfiguration();
        restored.readExternal(xml);
        assertEquals(options, restored.getOptions());
    }

    public void testJupyterRequiresAnInstalledVenvLauncher() throws Exception {
        var prefix = Files.createDirectories(work().resolve("owned venv/bin")).getParent();
        Files.writeString(prefix.resolve("pyvenv.cfg"), "home = owned");
        var type = ConfigurationTypeUtil.findConfigurationType(JupyterRunType.class);
        var run = (JupyterRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        run.getOptions().setWorkingDirectory(work().toString());
        run.getOptions().setEnvironmentKind("VENV");
        run.getOptions().setEnvironmentPrefix(prefix.toString());
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("does not contain jupyter"));
    }

    public void testVenvPathAndVariablesReachAnExplicitExecutable() throws Exception {
        var prefix = Files.createDirectories(work().resolve("owned venv/bin")).getParent();
        Files.writeString(prefix.resolve("pyvenv.cfg"), "home = owned");
        var probe = work().resolve("VenvVariables.java");
        Files.writeString(probe, """
                class VenvVariables {
                    public static void main(String[] args) throws Exception {
                        Thread.sleep(300);
                        System.out.println(System.getenv("VIRTUAL_ENV"));
                        System.out.println(System.getenv("PATH"));
                    }
                }
                """);
        var type = ConfigurationTypeUtil.findConfigurationType(ShellRunType.class);
        var run = (ShellRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        var options = run.getOptions();
        options.setCommand(ParametersListUtil.join(List.of(javaExecutable().toString())));
        options.setScript(probe.toString());
        options.setWorkingDirectory(work().toString());
        options.setEnvironmentKind("VENV");
        options.setEnvironmentPrefix(prefix.toString());
        options.setInheritEnvironment(false);
        options.getEnvironment().put("PATH", "owned-path-marker");
        try (var execution = launch(run)) {
            PlatformTestUtil.waitWithEventsDispatching("The venv variable fixture exits",
                    execution.process()::isProcessTerminated, 30);
            var output = execution.capture().getOutput();
            assertEquals(output.getStderr(), 0, execution.process().getExitCode().intValue());
            assertEquals(List.of(prefix.toString(), prefix.resolve("bin") + java.io.File.pathSeparator + "owned-path-marker"),
                    output.getStdout().lines().toList());
        }
    }
}
