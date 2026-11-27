package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.getRunContentManager
import com.intellij.driver.sdk.singleProject
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Test
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class SnakemakeRunUiTest {
    @Test
    fun createsAndRunsASnakemakeConfigurationInTheNativeRunWindow() {
        val project = VmIde.project("snakemake run")
        val workflow = project.resolve("owned workflow").createDirectories().resolve("Snakefile")
        workflow.writeText("rule all:\n")
        val probe = project.resolve("snakemake_probe.py")
        probe.writeText("""
            import sys
            from pathlib import Path

            action, path, cores, number, flag, label = sys.argv[1:]
            assert action == "--snakefile" and cores == "--cores" and number == "1" and flag == "--config"
            assert Path(path).resolve() == Path("owned workflow/Snakefile").resolve()
            assert Path(path).read_text(encoding="utf-8").strip() == "rule all:"
            Path("snakemake-launch-result.txt").write_text(label, encoding="utf-8")
            print("Owned Snakemake launcher received the workflow")
        """.trimIndent() + "\n")
        val result = project.resolve("snakemake-launch-result.txt")
        VmIde.context("snakemake-run", project).runIdeWithDriver(runTimeout = 12.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            runLocalScriptFromSettings(
                type = "KaryoForge Snakemake",
                fieldPrefix = "snakemakeRun",
                command = "\"" + VmIde.python.toAbsolutePath() + "\" -B \"" + probe.toAbsolutePath() + "\"",
                script = "owned workflow/Snakefile",
                arguments = "--cores 1 --config \"label=two words\""
            )
            val console = getRunContentManager(singleProject())
            awaitCondition("The Snakemake configuration runs in the native console") {
                result.exists() && console.getSelectedContent()?.getProcessHandler()?.isProcessTerminated() == true
            }
            check(result.readText() == "label=two words") { "The configured Snakemake launcher must receive the quoted label" }
            println("Ready: The Snakemake launcher received the selected workflow and arguments")
        }
        VmIde.assertNoConsentCrash()
    }
}
