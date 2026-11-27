package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.getRunContentManager
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.elements.accessibleTree
import com.intellij.driver.sdk.ui.components.elements.comboBox
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class SifRunUiTest {
    @Test
    fun selectsApptainerAndDeliversTheExplicitLinuxMapping() {
        val project = VmIde.project("local SIF run")
        project.resolve("pipeline.py").writeText("print('owned SIF script')\n")
        val probe = project.resolve("sif_engine_probe.py")
        probe.writeText("""
            import sys
            from pathlib import Path

            expected = [
                "exec", "--no-eval",
                "--bind", "/mnt/d/owned native project:/workspace",
                "--pwd", "/workspace", "/opt/owned image.sif",
                "python", "/workspace/pipeline.py", "two words", ""
            ]
            assert sys.argv[1:] == expected, repr(sys.argv[1:])
            Path("sif-ui-result.txt").write_text("owned native SIF command")
        """.trimIndent() + "\n")
        val result = project.resolve("sif-ui-result.txt")
        VmIde.context("sif-run", project).runIdeWithDriver(runTimeout = 12.minutes).useDriverAndCloseIde {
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
                    .shouldBe("The native Shell editor is ready", present, 2.minutes)
                textField { byAttribute("name", "shellPipelineCommand") }.text = "python"
                textField { byAttribute("name", "shellPipelineScript") }.text = "pipeline.py"
                textField { byAttribute("name", "shellPipelineArguments") }.text = "\"two words\" \"\""
                comboBox { byAttribute("name", "scriptRunTarget") }.selectItem("Apptainer")
                textField { byAttribute("name", "scriptLinuxWorkingDirectory") }
                    .shouldBe("The explicit Linux mapping is visible", present)
                textField { byAttribute("name", "scriptLinuxWorkingDirectory") }.text = "/mnt/d/owned native project"
                textField { byAttribute("name", "scriptContainerRuntime") }.text =
                    "\"" + VmIde.python.toAbsolutePath() + "\" -B \"" + probe.toAbsolutePath() + "\""
                textField { byAttribute("name", "scriptContainerImage") }.text = "/opt/owned image.sif"
                assertFalse(x { byAttribute("name", "findRunEnvironments") }.isEnabled())
                x { and(byClass("MainButton"), byAccessibleName("Run")) }.click()
            }
            val console = getRunContentManager(singleProject())
            awaitCondition("The explicit SIF command reaches the owned engine probe") {
                result.exists() && console.getSelectedContent()?.getProcessHandler()?.isProcessTerminated() == true
            }
            assertEquals("owned native SIF command", result.readText())
            println("Ready: The native Apptainer editor delivered the explicit Linux mapping and literal SIF command")
        }
        VmIde.assertNoConsentCrash()
    }
}
