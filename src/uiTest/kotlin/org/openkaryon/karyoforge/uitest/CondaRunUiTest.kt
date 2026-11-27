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
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class CondaRunUiTest {
    @Test
    fun selectsAnEnvironmentAndRunsThroughItsManager() {
        val project = VmIde.project("managed environment")
        project.resolve("owned prefix/conda-meta").createDirectories()
        val manager = project.resolve("manager_probe.py")
        manager.writeText("""
            import os, subprocess, sys
            from pathlib import Path

            assert sys.argv[1:4] == ["run", "--no-capture-output", "--prefix"]
            prefix = Path(sys.argv[4])
            assert prefix == Path.cwd() / "owned prefix"
            os.environ["CONDA_PREFIX"] = str(prefix)
            sys.exit(subprocess.run(sys.argv[5:]).returncode)
        """.trimIndent() + "\n")
        project.resolve("probe.py").writeText("""
            import os, sys
            from pathlib import Path

            assert sys.argv[1:] == ["two words", ""]
            assert Path(os.environ["CONDA_PREFIX"]) == Path.cwd() / "owned prefix"
            Path("environment-result.txt").write_text("owned managed run", encoding="utf-8")
        """.trimIndent() + "\n")
        val result = project.resolve("environment-result.txt")
        VmIde.context("conda-run", project).runIdeWithDriver(runTimeout = 12.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            invokeAction("editRunConfigurations", now = false)
            ui.dialog({ byTitle("Run/Debug Configurations") }) {
                x { byAccessibleName("Add New Configuration") }.click()
                ui.accessibleTree { byClass("MyTree") }.clickPath("KaryoForge Shell pipeline")
                textField { byAttribute("name", "shellPipelineCommand") }.text =
                    "\"" + VmIde.python.toAbsolutePath() + "\" -B"
                textField { byAttribute("name", "shellPipelineScript") }.text = "probe.py"
                textField { byAttribute("name", "shellPipelineArguments") }.text = "\"two words\" \"\""
                comboBox { byAttribute("name", "runEnvironmentKind") }.selectItem("Conda")
                textField { byAttribute("name", "runEnvironmentPrefix") }.text = "owned prefix"
                textField { byAttribute("name", "runEnvironmentManager") }.text =
                    "\"" + VmIde.python.toAbsolutePath() + "\" -B \"" + manager.toAbsolutePath() + "\""
                x { and(byClass("MainButton"), byAccessibleName("Run")) }.click()
            }
            val console = getRunContentManager(singleProject())
            awaitCondition("The managed configuration finishes in the native console") {
                result.exists() && console.getSelectedContent()?.getProcessHandler()?.isProcessTerminated() == true
            }
            check(result.readText() == "owned managed run")
            println("Ready: The selected environment manager received the prefix and literal arguments")
        }
        VmIde.assertNoConsentCrash()
    }
}
