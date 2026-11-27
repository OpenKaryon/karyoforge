package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.getRunContentManager
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.accessibleTree
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Test
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class ShellPipelineUiTest {
    @Test
    fun createsAShellPipelineAndRunsItInTheNativeConsole() {
        val project = VmIde.project("shell pipeline")
        val scripts = project.resolve("scripts with spaces").createDirectories()
        scripts.resolve("owned_probe.py").writeText("""
            import json, sys
            from pathlib import Path

            Path("launch-result.json").write_text(json.dumps(sys.argv[1:]), encoding="utf-8")
            print("Owned Shell pipeline finished", flush=True)
        """.trimIndent() + "\n")
        val result = project.resolve("launch-result.json")
        VmIde.context("shell-pipeline", project).runIdeWithDriver(runTimeout = 12.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            invokeAction("editRunConfigurations", now = false)
            ui.dialog({ byTitle("Run/Debug Configurations") }) {
                x { byAccessibleName("Add New Configuration") }.click()
                ui.accessibleTree { byClass("MyTree") }.clickPath("KaryoForge Shell pipeline")

                textField { or(byAttribute("name", "shellPipelineCommand"), byAccessibleName("Executable and options:")) }.text =
                    "\"" + VmIde.python.toAbsolutePath() + "\" -B"
                textField { or(byAttribute("name", "shellPipelineScript"), byAccessibleName("Script:")) }.text =
                    "scripts with spaces/owned_probe.py"
                textField { or(byAttribute("name", "shellPipelineArguments"), byAccessibleName("Arguments:")) }.text =
                    "\"two words\" \"literal;\$()\" \"\""
                x { and(byClass("MainButton"), byAccessibleName("Run")) }.click()
            }

            val console = getRunContentManager(singleProject())
            awaitCondition("The selected Shell configuration runs in the native console") {
                result.exists() && console.getSelectedContent()?.getProcessHandler()?.isProcessTerminated() == true
            }
            check(result.readText() == "[\"two words\", \"literal;\$()\", \"\"]") {
                "The pipeline must receive the configured arguments in the project directory"
            }
            println("Ready: The Shell pipeline received the configured literal arguments")
        }
        VmIde.assertNoConsentCrash()
    }
}
