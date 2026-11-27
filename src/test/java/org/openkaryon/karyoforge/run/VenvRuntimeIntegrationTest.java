package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.testFramework.PlatformTestUtil;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public final class VenvRuntimeIntegrationTest extends ScriptRunTestCase {
    public void testTheSelectedVenvProvidesPythonAndItsProcessEnvironment() throws Exception {
        var prefix = Path.of(System.getProperty("karyoforge.run.venv")).toAbsolutePath().normalize();
        var script = work().resolve("owned venv probe.py");
        Files.writeString(script, """
                import os, sys
                from pathlib import Path

                expected = Path(os.environ["EXPECTED_VENV"]).resolve()
                assert Path(sys.prefix).resolve() == expected
                assert sys.prefix != sys.base_prefix
                assert Path(os.environ["VIRTUAL_ENV"]).resolve() == expected
                assert Path(os.environ["PATH"].split(os.pathsep)[0]).resolve() == (expected / ("Scripts" if os.name == "nt" else "bin")).resolve()
                assert os.environ["PATH"].endswith(os.pathsep + "owned-path-marker")
                assert sys.argv[1:] == ["two words", ""]
                Path("venv-result.txt").write_text("owned venv result", encoding="utf-8")
                print("Owned venv interpreter ran")
                print("Owned venv stderr", file=sys.stderr)
                sys.exit(7)
                """);
        var type = ConfigurationTypeUtil.findConfigurationType(ShellRunType.class);
        var run = (ShellRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        var options = run.getOptions();
        options.setCommand("python3.14 -B");
        options.setWorkingDirectory(work().toString());
        options.setScript(script.getFileName().toString());
        options.setArguments("\"two words\" \"\"");
        options.setEnvironmentKind("VENV");
        options.setEnvironmentPrefix(prefix.toString());
        options.setInheritEnvironment(false);
        options.setEnvironment(new LinkedHashMap<>(Map.of(
                "EXPECTED_VENV", prefix.toString(),
                SystemInfo.isWindows ? "Path" : "PATH", "owned-path-marker")));
        try (var execution = launch(run)) {
            PlatformTestUtil.waitWithEventsDispatching("The selected venv script exits",
                    execution.process()::isProcessTerminated, 40);
            var output = execution.capture().getOutput();
            assertEquals(output.getStdout() + output.getStderr(), 7, execution.process().getExitCode().intValue());
            assertTrue(output.getStdout().contains("Owned venv interpreter ran"));
            assertTrue(output.getStderr().contains("Owned venv stderr"));
            assertEquals("owned venv result", Files.readString(work().resolve("venv-result.txt")));
        }
    }
}
