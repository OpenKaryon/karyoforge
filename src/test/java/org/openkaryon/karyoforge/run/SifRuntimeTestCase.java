package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.testFramework.PlatformTestUtil;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

abstract class SifRuntimeTestCase extends ScriptRunTestCase {
    protected abstract String runtimeKind();

    public void testActualSifReadsMountedFilesAndPreservesLiteralArgumentsAndVariables() throws Exception {
        String kind = runtimeKind();
        Path hostRoot = Path.of(System.getProperty("karyoforge.sif.host.directory")).toRealPath();
        Path fixture = Files.createTempDirectory(hostRoot, "native-sif-");
        try (AutoCloseable cleanup = () -> removeFixture(fixture)) {
            Files.writeString(fixture.resolve("input.txt"), "biology-data");
            Files.writeString(fixture.resolve("probe.py"), """
                    import os, sys, time
                    from pathlib import Path
                    time.sleep(0.5)
                    assert Path.cwd() == Path("/workspace")
                    assert Path("input.txt").read_text() == "biology-data"
                    assert sys.argv[1:] == ["two words", "", "literal;$()"]
                    assert os.environ["OPENKARYON_RUN_VALUE"] == Path("expected-env.txt").read_text()
                    Path("sif-result.txt").write_text("owned actual SIF")
                    print("owned SIF stdout", flush=True)
                    print("owned SIF stderr", file=sys.stderr, flush=True)
                    sys.exit(7)
                    """);
            var factory = ConfigurationTypeUtil.findConfigurationType(ShellRunType.class).getConfigurationFactories()[0];
            var run = (ShellRunConfiguration) RunManager.getInstance(getProject()).createConfiguration(getName(), factory).getConfiguration();
            var options = run.getOptions();
            options.setRunTarget(kind.toUpperCase(java.util.Locale.ROOT));
            options.setContainerRuntime(required(kind, "command"));
            options.setContainerImage(required(kind, "image"));
            options.setLinuxWorkingDirectory(required(kind, "directory").replaceAll("/+$", "") + "/" + fixture.getFileName());
            options.setWorkingDirectory(fixture.toString());
            options.setCommand("python");
            options.setScript("probe.py");
            options.setArguments("\"two words\" \"\" \"literal;$()\"");
            options.setInheritEnvironment(false);
            for (String value : List.of("comma,=equals;$(literal) \"quote\"\nnext line", "ends with quote\"")) {
                Files.writeString(fixture.resolve("expected-env.txt"), value);
                Files.deleteIfExists(fixture.resolve("sif-result.txt"));
                options.getEnvironment().put("OPENKARYON_RUN_VALUE", value);
                run.checkConfiguration();
                try (var execution = launch(run)) {
                    PlatformTestUtil.waitWithEventsDispatching("The actual local SIF process exits",
                            execution.process()::isProcessTerminated, 60);
                    var output = execution.capture().getOutput();
                    assertEquals(output.getStdout() + output.getStderr(), 7, execution.process().getExitCode().intValue());
                    assertTrue(output.getStdout(), output.getStdout().contains("owned SIF stdout"));
                    assertTrue(output.getStderr(), output.getStderr().contains("owned SIF stderr"));
                    assertEquals("owned actual SIF", Files.readString(fixture.resolve("sif-result.txt")));
                    assertNull(execution.process().getUserData(OwnedContainerProcessHandler.CONTAINER_NAME));
                }
            }
        }
    }

    private void removeFixture(Path fixture) throws Exception {
        // Only the four files created by this fixture may be removed.
        for (String name : List.of("input.txt", "probe.py", "expected-env.txt", "sif-result.txt")) Files.deleteIfExists(fixture.resolve(name));
        PlatformTestUtil.waitWithEventsDispatching("The mounted fixture directory is released: " + fixture.getFileName(), () -> {
            try {
                Files.deleteIfExists(fixture);
                return true;
            } catch (java.nio.file.FileSystemException delayedRelease) {
                return false;
            } catch (java.io.IOException failure) {
                throw new java.io.UncheckedIOException(failure);
            }
        }, 15);
    }

    private String required(String kind, String field) {
        String value = System.getProperty("karyoforge.sif." + kind + "." + field, "");
        assertFalse("Supply an explicitly prepared " + kind + " " + field, value.isBlank());
        return value;
    }
}
