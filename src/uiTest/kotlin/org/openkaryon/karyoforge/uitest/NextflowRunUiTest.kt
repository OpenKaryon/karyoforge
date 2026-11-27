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

class NextflowRunUiTest {
    @Test
    fun createsAndRunsANextflowConfigurationInTheNativeRunWindow() {
        val project = VmIde.project("nextflow run")
        val workflow = project.resolve("owned workflow").createDirectories().resolve("main.nf")
        workflow.writeText("workflow {}\n")
        val probe = project.resolve("nextflow_probe.py")
        probe.writeText("""
            import sys
            from pathlib import Path

            action, path, flag, label = sys.argv[1:]
            assert action == "run" and flag == "--label"
            assert Path(path).resolve() == Path("owned workflow/main.nf").resolve()
            assert Path(path).read_text(encoding="utf-8").strip() == "workflow {}"
            Path("nextflow-launch-result.txt").write_text(label, encoding="utf-8")
            print("Owned Nextflow launcher received the workflow")
        """.trimIndent() + "\n")
        val result = project.resolve("nextflow-launch-result.txt")
        VmIde.context("nextflow-run", project).runIdeWithDriver(runTimeout = 12.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            runLocalScriptFromSettings(
                type = "KaryoForge Nextflow",
                fieldPrefix = "nextflowRun",
                command = "\"" + VmIde.python.toAbsolutePath() + "\" -B \"" + probe.toAbsolutePath() + "\"",
                script = "owned workflow/main.nf",
                arguments = "--label \"two words\""
            )
            val console = getRunContentManager(singleProject())
            awaitCondition("The Nextflow configuration runs in the native console") {
                result.exists() && console.getSelectedContent()?.getProcessHandler()?.isProcessTerminated() == true
            }
            check(result.readText() == "two words") { "The configured Nextflow launcher must receive the quoted label" }
            println("Ready: The Nextflow launcher received the selected workflow and arguments")
        }
        VmIde.assertNoConsentCrash()
    }
}
