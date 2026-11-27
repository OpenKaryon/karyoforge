package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.testFramework.PlatformTestUtil;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public final class RenvRuntimeIntegrationTest extends ScriptRunTestCase {
    public void testSelectedRenvProjectLoadsBeforeTheOwnedScript() throws Exception {
        var directory = work();
        var prefix = Files.createDirectories(directory.resolve("renv's project"));
        Files.writeString(prefix.resolve("renv.lock"), "{\"R\":{\"Version\":\"4.6.2\"},\"Packages\":{}}");
        Files.writeString(directory.resolve(".Rprofile"), "stop('The workspace startup profile must be bypassed')");
        var script = directory.resolve("quoted 'analysis.R");
        Files.writeString(script, """
                stopifnot(identical(commandArgs(trailingOnly = TRUE), c("two words", "")))
                expected <- normalizePath(Sys.getenv("EXPECTED_RENV_PROJECT"), winslash = "/")
                expected_work <- normalizePath(Sys.getenv("EXPECTED_WORKING_DIRECTORY"), winslash = "/")
                stopifnot(identical(normalizePath(getwd(), winslash = "/"), expected_work))
                stopifnot(identical(normalizePath(renv::project(), winslash = "/"), expected))
                stopifnot(startsWith(normalizePath(.libPaths()[1], winslash = "/"), expected))
                writeLines("owned renv result", file.path(Sys.getenv("EXPECTED_WORKING_DIRECTORY"), "renv-result.txt"))
                cat("Owned renv project loaded\\n")
                """);
        var type = ConfigurationTypeUtil.findConfigurationType(RScriptRunType.class);
        var run = (RScriptRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        var options = run.getOptions();
        options.setCommand(System.getProperty("karyoforge.rscript.command"));
        options.setScript(script.getFileName().toString());
        options.setWorkingDirectory(directory.toString());
        options.setEnvironmentKind("RENV");
        options.setEnvironmentPrefix(prefix.getFileName().toString());
        options.setArguments("\"two words\" \"\"");
        options.setEnvironment(new LinkedHashMap<>(Map.of(
                "R_LIBS_USER", System.getProperty("karyoforge.renv.library"),
                "EXPECTED_RENV_PROJECT", prefix.toString(),
                "EXPECTED_WORKING_DIRECTORY", directory.toString(),
                "RENV_PATHS_ROOT", directory.resolve("renv-root").toString(),
                "RENV_CONFIG_AUTO_SNAPSHOT", "FALSE",
                "RENV_CONFIG_SYNCHRONIZED_CHECK", "FALSE",
                "RENV_CONFIG_SANDBOX_ENABLED", "FALSE",
                "RENV_CONFIG_REPOS_OVERRIDE", "file:///owned-offline-fixture")));
        try (var execution = launch(run)) {
            PlatformTestUtil.waitWithEventsDispatching("The owned renv script terminates",
                    execution.process()::isProcessTerminated, 60);
            var output = execution.capture().getOutput();
            assertEquals(output.getStdout() + output.getStderr(), 0, execution.process().getExitCode().intValue());
            assertTrue(output.getStdout(), output.getStdout().contains("Owned renv project loaded"));
            assertEquals("owned renv result", Files.readString(directory.resolve("renv-result.txt")).strip());
        }
    }
}
