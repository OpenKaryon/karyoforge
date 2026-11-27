package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.getRunContentManager
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.elements.accessibleTree
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Test
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class JupyterRunUiTest {
    @Test
    fun createsAndRunsAJupyterConfigurationWithTheSelectedPort() {
        val project = VmIde.project("jupyter run")
        val probe = project.resolve("jupyter_probe.py")
        probe.writeText("""
            import sys
            from pathlib import Path

            assert sys.argv[1:] == [
                "lab", "--no-browser", "--ServerApp.ip=127.0.0.1",
                "--ServerApp.port=9123", "--ServerApp.port_retries=0", "--ServerApp.root_dir=."
            ]
            Path("jupyter-result.txt").write_text("owned Jupyter launch", encoding="utf-8")
            print("Owned Jupyter launcher received the server options")
        """.trimIndent() + "\n")
        val result = project.resolve("jupyter-result.txt")
        VmIde.context("jupyter-run", project).runIdeWithDriver(runTimeout = 12.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            invokeAction("editRunConfigurations", now = false)
            ui.dialog({ byTitle("Run/Debug Configurations") }) {
                x { byAccessibleName("Add New Configuration") }.click()
                ui.accessibleTree { byClass("MyTree") }.doubleClickPath("KaryoForge Jupyter")
                textField { byAttribute("name", "jupyterRunCommand") }.text =
                    "\"" + VmIde.python.toAbsolutePath() + "\" -B \"" + probe.toAbsolutePath() + "\""
                textField { byAttribute("name", "jupyterRunPort") }.text = "9123"
                x { and(byClass("MainButton"), byAccessibleName("Run")) }.click()
            }
            val console = getRunContentManager(singleProject())
            awaitCondition("The Jupyter configuration finishes in the native console") {
                result.exists() && console.getSelectedContent()?.getProcessHandler()?.isProcessTerminated() == true
            }
            check(result.readText() == "owned Jupyter launch")
            println("Ready: The Jupyter launcher received the selected port and server arguments")
        }
        VmIde.assertNoConsentCrash()
    }
}
