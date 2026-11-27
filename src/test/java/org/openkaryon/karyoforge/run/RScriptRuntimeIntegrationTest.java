package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.testFramework.PlatformTestUtil;

import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

public final class RScriptRuntimeIntegrationTest extends ScriptRunTestCase {
    public void testNativeRunnerExecutesRAndReportsOutputAndExitStatus() throws Exception {
        var directory = work();
        var script = Files.createDirectories(directory.resolve("owned R scripts")).resolve("main.R");
        Files.writeString(script, """
                args <- commandArgs(trailingOnly = TRUE)
                stopifnot(identical(args, c("two words", "literal;$()", "")))
                stopifnot(Sys.getenv("KARYOFORGE_R_VALUE") == "selected value")
                writeLines("owned R result", "r-result.txt")
                cat("Owned R script finished\\n")
                message("owned R stderr")
                quit(status = 7)
                """);
        var type = ConfigurationTypeUtil.findConfigurationType(RScriptRunType.class);
        var run = (RScriptRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        var options = run.getOptions();
        options.setCommand(System.getProperty("karyoforge.rscript.command"));
        options.setScript("owned R scripts/main.R");
        options.setWorkingDirectory(directory.toString());
        options.setArguments("\"two words\" \"literal;$()\" \"\"");
        options.setEnvironment(new LinkedHashMap<>(Map.of("KARYOFORGE_R_VALUE", "selected value")));
        try (var execution = launch(run)) {
            PlatformTestUtil.waitWithEventsDispatching("The owned R script terminates",
                    execution.process()::isProcessTerminated, 45);
            var output = execution.capture().getOutput();
            assertEquals(output.getStdout() + output.getStderr(), 7, execution.process().getExitCode().intValue());
            assertTrue(output.getStdout().contains("Owned R script finished"));
            assertTrue(output.getStderr().contains("owned R stderr"));
            assertEquals("owned R result", Files.readString(directory.resolve("r-result.txt")).strip());
        }
    }
}
