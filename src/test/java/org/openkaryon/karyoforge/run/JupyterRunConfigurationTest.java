package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.execution.configurations.RuntimeConfigurationError;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.execution.ParametersListUtil;
import org.jdom.Element;

import java.nio.file.Files;
import java.util.List;

public final class JupyterRunConfigurationTest extends ScriptRunTestCase {
    public void testPortValidationAndSettingsRoundTrip() throws Exception {
        var run = newRun();
        assertEquals("jupyter", run.getOptions().getCommand());
        assertEquals(8888, run.getOptions().getPort());
        assertNull(run.getOptions().getScript());
        run.getOptions().setWorkingDirectory(work().toString());
        run.checkConfiguration();
        for (int invalid : new int[] {0, -1, 65536}) {
            run.getOptions().setPort(invalid);
            assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration)
                    .getMessage().contains("port"));
        }
        run.getOptions().setPort(9123);
        var saved = new Element("configuration");
        run.writeExternal(saved);
        var restored = newRun();
        restored.readExternal(saved);
        assertEquals(run.getOptions(), restored.getOptions());
        restored.checkConfiguration();
    }

    public void testNativeRunnerUsesTheSelectedServerArgumentsAndNotebook() throws Exception {
        var directory = work();
        var notebook = directory.resolve("selected notebook.ipynb");
        Files.writeString(notebook, "{}");
        var probe = directory.resolve("JupyterArguments.java");
        Files.writeString(probe, """
                class JupyterArguments {
                    public static void main(String[] args) throws Exception {
                        Thread.sleep(300);
                        for (String argument : args) System.out.println("argument=" + argument);
                    }
                }
                """);
        var run = newRun();
        var options = run.getOptions();
        options.setCommand(ParametersListUtil.join(List.of(javaExecutable().toString(), probe.toString())));
        options.setWorkingDirectory(directory.toString());
        options.setScript(notebook.getFileName().toString());
        options.setPort(9123);
        options.setArguments("--ServerApp.base_url=/owned");
        try (var execution = launch(run)) {
            PlatformTestUtil.waitWithEventsDispatching("The Jupyter argument fixture exits",
                    execution.process()::isProcessTerminated, 30);
            assertEquals(0, execution.process().getExitCode().intValue());
            assertEquals(List.of("argument=lab", "argument=--no-browser", "argument=--ServerApp.ip=127.0.0.1",
                    "argument=--ServerApp.port=9123", "argument=--ServerApp.port_retries=0",
                    "argument=--ServerApp.root_dir=.", "argument=" + notebook, "argument=--ServerApp.base_url=/owned"),
                    execution.capture().getOutput().getStdout().lines().toList());
        }
    }

    private JupyterRunConfiguration newRun() {
        var type = ConfigurationTypeUtil.findConfigurationType(JupyterRunType.class);
        return (JupyterRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
    }
}
