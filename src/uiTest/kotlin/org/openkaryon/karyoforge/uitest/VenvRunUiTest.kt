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
import java.util.concurrent.TimeUnit
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class VenvRunUiTest {
    @Test
    fun selectsAnExistingVenvAndRunsItsPython() {
        val project = VmIde.project("venv run")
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
        VmIde.context("venv-run", project).runIdeWithDriver(runTimeout = 12.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            invokeAction("editRunConfigurations", now = false)
            awaitCondition("The native run editor is ready", 2.minutes) {
                ui.dialog({ byTitle("Run/Debug Configurations") }).present()
            }
            ui.dialog({ byTitle("Run/Debug Configurations") }) {
                x { byAccessibleName("Add New Configuration") }.click()
                ui.accessibleTree { byClass("MyTree") }.doubleClickPath("KaryoForge Shell pipeline")
                textField { byAttribute("name", "shellPipelineCommand") }.text = "python -B"
                textField { byAttribute("name", "shellPipelineScript") }.text = "owned_probe.py"
                textField { byAttribute("name", "shellPipelineArguments") }.text = "\"two words\" \"\""
                comboBox { byAttribute("name", "runEnvironmentKind") }.selectItem("Python venv")
                textField { byAttribute("name", "runEnvironmentPrefix") }.text = "owned venv"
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
            println("Ready: The selected venv provided Python, PATH and literal arguments")
        }
        VmIde.assertNoConsentCrash()
    }
}
