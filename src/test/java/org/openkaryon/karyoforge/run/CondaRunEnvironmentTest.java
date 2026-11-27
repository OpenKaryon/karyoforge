package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.execution.configurations.RuntimeConfigurationError;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.execution.ParametersListUtil;
import org.jdom.Element;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

public final class CondaRunEnvironmentTest extends ScriptRunTestCase {
    public void testLegacySettingsAndManagedEnvironmentRoundTrip() throws Exception {
        var run = newRun();
        run.readExternal(new Element("configuration"));
        assertEquals("LOCAL", run.getOptions().getEnvironmentKind());
        var options = run.getOptions();
        options.setEnvironmentKind("MICROMAMBA");
        options.setEnvironmentPrefix("owned prefix");
        options.setEnvironmentManager("manager --no-rc");
        var saved = new Element("configuration");
        run.writeExternal(saved);
        var restored = newRun();
        restored.readExternal(saved);
        assertEquals(options, restored.getOptions());
        var cloned = (ShellRunConfiguration) restored.clone();
        cloned.getOptions().setEnvironmentKind("LOCAL");
        assertEquals("MICROMAMBA", restored.getOptions().getEnvironmentKind());
    }

    public void testMissingPrefixesManagersAndUnknownKindsAreRejected() throws Exception {
        var run = newRun();
        var options = run.getOptions();
        options.setWorkingDirectory(work().toString());
        options.setScript(null);
        options.setArguments("--version");
        options.setEnvironmentKind("CONDA");
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("prefix"));
        options.setEnvironmentPrefix("missing");
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("installed"));
        Files.createDirectories(work().resolve("owned prefix/conda-meta"));
        options.setEnvironmentPrefix("owned prefix");
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("manager"));
        options.setEnvironmentKind("unknown");
        assertTrue(org.junit.Assert.assertThrows(RuntimeConfigurationError.class, run::checkConfiguration).getMessage().contains("supported"));
        options.setEnvironmentKind("LOCAL");
        run.checkConfiguration();
    }

    public void testManagersReceiveTheCompleteStructuredCommand() throws Exception {
        var prefix = Files.createDirectories(work().resolve("owned prefix/conda-meta")).getParent();
        var probe = work().resolve("ManagerProbe.java");
        Files.writeString(probe, """
                class ManagerProbe {
                    public static void main(String[] args) throws Exception {
                        Thread.sleep(300);
                        for (String arg : args) System.out.println("argument=" + arg);
                    }
                }
                """);
        for (String kind : List.of("CONDA", "MAMBA", "MICROMAMBA")) {
            var run = newRun();
            var options = run.getOptions();
            options.setCommand("owned-program --fixed");
            options.setScript(null);
            options.setWorkingDirectory(work().toString());
            options.setArguments("\"two words\" \"\"");
            options.setEnvironmentKind(kind);
            options.setEnvironmentPrefix("owned prefix");
            options.setEnvironmentManager(ParametersListUtil.join(List.of(javaExecutable().toString(), probe.toString())));
            var expected = new ArrayList<>(List.of("argument=run"));
            if (kind.equals("CONDA")) expected.add("argument=--no-capture-output");
            expected.addAll(List.of("argument=--prefix", "argument=" + prefix, "argument=owned-program",
                    "argument=--fixed", "argument=two words", "argument="));
            try (var execution = launch(run)) {
                PlatformTestUtil.waitWithEventsDispatching("The selected environment manager exits",
                        execution.process()::isProcessTerminated, 30);
                assertEquals(0, execution.process().getExitCode().intValue());
                assertEquals(expected, execution.capture().getOutput().getStdout().lines().toList());
            }
        }
    }

    private ShellRunConfiguration newRun() {
        var type = ConfigurationTypeUtil.findConfigurationType(ShellRunType.class);
        return (ShellRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
    }
}
