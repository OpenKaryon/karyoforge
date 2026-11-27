package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.getRunContentManager
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.elements.accessibleTree
import com.intellij.driver.sdk.ui.components.elements.comboBox
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertFalse
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class RenvRunUiTest {
    @Test
    fun selectsAnRenvProjectAndRunsTheNativeConfiguration() {
        val project = VmIde.project("renv run")
        project.resolve("owned renv's project").createDirectories().resolve("renv.lock").writeText("{}")
        project.resolve("analysis.R").writeText("print(42)\n")
        val probe = project.resolve("renv_probe.py")
        probe.writeText("""
            import json, sys
            from pathlib import Path

            assert sys.argv[1:3] == ["--vanilla", "-e"]
            expression = sys.argv[3]
            prefix = "renv::load(project="
            assert expression.startswith(prefix)
            text = expression[len(prefix):]
            selected, end = json.JSONDecoder().raw_decode(text)
            assert Path(selected) == Path.cwd() / "owned renv's project"
            text = text[end:]
            assert text.startswith(");source(")
            text = text[len(");source("):]
            source, end = json.JSONDecoder().raw_decode(text)
            assert Path(source) == Path.cwd() / "analysis.R"
            assert text[end:] == ",chdir=FALSE)"
            assert sys.argv[4:] == ["two words", ""]
            Path("renv-ui-result.txt").write_text("owned renv launch", encoding="utf-8")
        """.trimIndent() + "\n")
        val result = project.resolve("renv-ui-result.txt")
        VmIde.context("renv-run", project).runIdeWithDriver(runTimeout = 12.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            invokeAction("editRunConfigurations", now = false)
            ui.dialog({ byTitle("Run/Debug Configurations") }) {
                x { byAccessibleName("Add New Configuration") }.click()
                ui.accessibleTree { byClass("MyTree") }.doubleClickPath("KaryoForge R script")
                textField { byAttribute("name", "rScriptRunCommand") }.text =
                    "\"" + VmIde.python.toAbsolutePath() + "\" -B \"" + probe.toAbsolutePath() + "\""
                textField { byAttribute("name", "rScriptRunScript") }.text = "analysis.R"
                textField { byAttribute("name", "rScriptRunArguments") }.text = "\"two words\" \"\""
                comboBox { byAttribute("name", "runEnvironmentKind") }.selectItem("R renv project")
                textField { byAttribute("name", "runEnvironmentPrefix") }.text = "owned renv's project"
                assertFalse(textField { byAttribute("name", "runEnvironmentManager") }.isEnabled())
                x { and(byClass("MainButton"), byAccessibleName("Run")) }.click()
            }
            val console = getRunContentManager(singleProject())
            awaitCondition("The renv configuration finishes in the native console") {
                console.getSelectedContent()?.getProcessHandler()?.isProcessTerminated() == true
            }
            check(result.exists() && result.readText() == "owned renv launch") {
                "The renv configuration must forward the selected project and script arguments"
            }
            println("Ready: The renv configuration forwarded the selected project and literal arguments")
        }
        VmIde.assertNoConsentCrash()
    }
}
