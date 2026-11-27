package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.getRunContentManager
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.elements.accessibleTree
import com.intellij.driver.sdk.ui.components.elements.comboBox
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.list
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import java.awt.event.KeyEvent
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertEquals
import java.util.concurrent.TimeUnit
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class EnvironmentDiscoveryUiTest {
    @Test
    fun discoveryRequiresExplicitSelectionAndRunsTheChosenVenv() {
        val project = VmIde.project("environment discovery")
        val prefix = project.resolve("owned venv")
        val creation = ProcessBuilder(VmIde.python.toString(), "-m", "venv", "--without-pip", prefix.toString())
            .redirectErrorStream(true).start()
        try {
            check(creation.waitFor(60, TimeUnit.SECONDS)) { "The owned venv creation timed out" }
            check(creation.exitValue() == 0) { creation.inputStream.bufferedReader().readText() }
        } finally {
            if (creation.isAlive) creation.destroyForcibly()
        }
        project.resolve("owned_probe.py").writeText("""
            import os, sys
            from pathlib import Path

            expected = Path.cwd() / "owned venv"
            assert Path(sys.prefix) == expected
            assert sys.prefix != sys.base_prefix
            assert Path(os.environ["VIRTUAL_ENV"]) == expected
            assert Path(os.environ["PATH"].split(os.pathsep)[0]) == expected / "Scripts"
            assert sys.argv[1:] == ["two words", ""]
            Path("venv-ui-result.txt").write_text("owned venv run", encoding="utf-8")
        """.trimIndent() + "\n")
        val result = project.resolve("venv-ui-result.txt")
        VmIde.context("environment-discovery", project).runIdeWithDriver(runTimeout = 12.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            invokeAction("editRunConfigurations", now = false)
            awaitCondition("The native run editor is ready", 2.minutes) {
                ui.dialog({ byTitle("Run/Debug Configurations") }).present()
            }
            ui.dialog({ byTitle("Run/Debug Configurations") }) {
                x { byAccessibleName("Add New Configuration") }.click()
                val types = ui.accessibleTree { byClass("MyTree") }
                val shellType = requireNotNull(types.findExpandedPath("KaryoForge Shell pipeline", fullMatch = true))
                types.fixture.selectRow(shellType.row)
                textField { byAttribute("name", "shellPipelineCommand") }
                    .shouldBe("The native Shell configuration editor is ready", present, 2.minutes)
                textField { byAttribute("name", "shellPipelineCommand") }.text = "python -B"
                textField { byAttribute("name", "shellPipelineScript") }.text = "owned_probe.py"
                textField { byAttribute("name", "shellPipelineArguments") }.text = "\"two words\" \"\""
                val kind = comboBox { byAttribute("name", "runEnvironmentKind") }
                val selectedPrefix = textField { byAttribute("name", "runEnvironmentPrefix") }
                val find = x { byAttribute("name", "findRunEnvironments") }
                find.click()
                val choices = ui.list { byAccessibleName("Existing run environments") }
                choices.shouldBe("Discovery shows the existing project venv", present, 2.minutes)
                assertEquals(1, choices.items.size)
                assertEquals("Local", kind.getSelectedItem())
                assertEquals("", selectedPrefix.text)
                choices.keyboard { hotKey(KeyEvent.VK_ESCAPE) }
                choices.waitNotFound(2.minutes)
                assertEquals("Local", kind.getSelectedItem())
                assertEquals("", selectedPrefix.text)
                find.click()
                val repeatedChoices = ui.list { byAccessibleName("Existing run environments") }
                repeatedChoices.shouldBe("Explicit discovery can be repeated", present, 2.minutes)
                repeatedChoices.clickItem(repeatedChoices.items.single())
                awaitCondition("The chosen existing venv appears in the run editor") {
                    kind.getSelectedItem() == "Python venv" && selectedPrefix.text == prefix.toString()
                }
                assertFalse(textField { byAttribute("name", "runEnvironmentManager") }.isEnabled())
                x { and(byClass("MainButton"), byAccessibleName("Run")) }.click()
            }
            val console = getRunContentManager(singleProject())
            awaitCondition("The selected venv Python finishes in the native console") {
                console.getSelectedContent()?.getProcessHandler()?.isProcessTerminated() == true
            }
            check(result.exists() && result.readText() == "owned venv run") {
                "The selected venv must provide its interpreter and process environment"
            }
            println("Ready: Discovery and dismissal left the selection unchanged until explicit choice")
            println("Ready: The discovered venv provided Python, PATH and literal arguments")
        }
        VmIde.assertNoConsentCrash()
    }
}
