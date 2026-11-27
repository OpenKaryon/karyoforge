package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.execution.ParametersListUtil;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class CondaRuntimeIntegrationTest extends ScriptRunTestCase {
    public void testCondaRunsTheSelectedEnvironment() throws Exception { verifyManager("CONDA", "conda"); }

    public void testMambaRunsTheSelectedEnvironment() throws Exception { verifyManager("MAMBA", "mamba"); }

    public void testMicromambaRunsTheSelectedEnvironment() throws Exception { verifyManager("MICROMAMBA", "micromamba"); }

    private void verifyManager(String kind, String property) throws Exception {
        var prefix = Path.of(System.getProperty("karyoforge.conda.prefix")).toAbsolutePath().normalize();
        var managerRoot = Files.createDirectories(work().resolve("mamba-root"));
        String selectedManager = System.getProperty("karyoforge." + property + ".manager");
        var inventory = com.intellij.util.concurrency.AppExecutorUtil.getAppExecutorService().submit(() ->
                RunEnvironmentDiscovery.INSTANCE.discover(work(), RunEnvironmentKind.valueOf(kind), selectedManager,
                        Map.of("CONDA_ENVS_PATH", prefix.getParent().toString(),
                                "MAMBA_ROOT_PREFIX", managerRoot.toString()), true))
                .get(20, java.util.concurrent.TimeUnit.SECONDS);
        assertEmpty(inventory.getProblems());
        assertTrue("The installed manager must discover the selected installed prefix",
                inventory.getCandidates().stream().anyMatch(c -> c.getKind().name().equals(kind) && c.getPath().equals(prefix)));
        var probe = work().resolve("EnvironmentProbe.java");
        Files.writeString(probe, """
                import java.nio.file.Path;
                import java.util.List;

                class EnvironmentProbe {
                    public static void main(String[] args) throws Exception {
                        if (!List.of(args).equals(List.of("two words", ""))) throw new AssertionError("Changed arguments");
                        if (!Path.of(System.getenv("CONDA_PREFIX")).toRealPath().equals(Path.of(System.getenv("EXPECTED_PREFIX")).toRealPath()))
                            throw new AssertionError("Wrong selected prefix");
                        System.out.println("Owned environment ran");
                        System.err.println("Owned environment stderr");
                        System.exit(7);
                    }
                }
                """);
        var type = ConfigurationTypeUtil.findConfigurationType(ShellRunType.class);
        var run = (ShellRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        var options = run.getOptions();
        options.setCommand(ParametersListUtil.join(List.of(javaExecutable().toString())));
        options.setScript(probe.getFileName().toString());
        options.setArguments("\"two words\" \"\"");
        options.setWorkingDirectory(work().toString());
        options.setEnvironmentKind(kind);
        options.setEnvironmentPrefix(prefix.toString());
        options.setEnvironmentManager(System.getProperty("karyoforge." + property + ".manager"));
        options.setEnvironment(new LinkedHashMap<>(Map.of("EXPECTED_PREFIX", prefix.toString(),
                "MAMBA_ROOT_PREFIX", work().resolve("mamba-root").toString())));
        try (var execution = launch(run)) {
            PlatformTestUtil.waitWithEventsDispatching("The managed environment process terminates",
                    execution.process()::isProcessTerminated, 60);
            var output = execution.capture().getOutput();
            assertEquals(output.getStdout() + output.getStderr(), 7, execution.process().getExitCode().intValue());
            assertTrue(output.getStdout(), output.getStdout().contains("Owned environment ran"));
            assertTrue(output.getStderr(), output.getStderr().contains("Owned environment stderr"));
        }
    }
}
