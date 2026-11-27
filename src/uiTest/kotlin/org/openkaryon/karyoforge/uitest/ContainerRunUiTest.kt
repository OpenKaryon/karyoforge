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
import kotlin.io.path.readLines
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class ContainerRunUiTest {
    @Test
    fun selectsDockerAndDeliversTheNativeCommandToAnOwnedEngineProbe() {
        val project = VmIde.project("container run")
        project.resolve("pipeline.py").writeText("print('owned image script')\n")
        val probe = project.resolve("engine_probe.py")
        probe.writeText("""
            import json, sys
            from pathlib import Path

            args = sys.argv[1:]
            if args[0] == "run":
                assert "--rm" in args and "--pull=never" in args and "--init" in args
                name = args[args.index("--name") + 1]
                label = args[args.index("--label") + 1]
                assert label == "org.openkaryon.karyoforge.run=" + name[len("karyoforge-"):]
                assert args[args.index("--mount") + 1] == "type=bind,source=" + str(Path.cwd()) + ",target=/workspace"
                assert args[args.index("--workdir") + 1] == "/workspace"
                start = args.index("--entrypoint")
                assert args[start:] == ["--entrypoint", "python", "owned-image:local", "/workspace/pipeline.py", "two words", ""]
                Path("container-ui-name.txt").write_text(name)
                Path("container-ui-result.txt").write_text("owned native Docker command")
            elif args[0] == "inspect":
                name = Path("container-ui-name.txt").read_text()
                assert args[-1] == name
                with Path("container-ui-inspections.txt").open("a") as output:
                    output.write("owned inspection\n")
                print("Error: No such object: " + name, file=sys.stderr)
                sys.exit(1)
            else:
                raise AssertionError("Unexpected command to the owned engine probe: " + repr(args))
        """.trimIndent() + "\n")
        val result = project.resolve("container-ui-result.txt")
        val inspections = project.resolve("container-ui-inspections.txt")
        VmIde.context("container-run", project).runIdeWithDriver(runTimeout = 12.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            invokeAction("editRunConfigurations", now = false)
            awaitCondition("The native run editor is ready", 2.minutes) {
                ui.dialog({ byTitle("Run/Debug Configurations") }).present()
            }
            ui.dialog({ byTitle("Run/Debug Configurations") }) {
                val add = x { byAccessibleName("Add New Configuration") }
                add.click()
                val types = ui.accessibleTree { byClass("MyTree") }
                val shellType = requireNotNull(types.findExpandedPath("KaryoForge Shell pipeline", fullMatch = true))
                types.fixture.selectRow(shellType.row)
                textField { byAttribute("name", "shellPipelineCommand") }
                    .shouldBe("The native Shell editor is ready", present, 2.minutes)
                textField { byAttribute("name", "shellPipelineCommand") }.text = "python"
                textField { byAttribute("name", "shellPipelineScript") }.text = "pipeline.py"
                textField { byAttribute("name", "shellPipelineArguments") }.text = "\"two words\" \"\""
                comboBox { byAttribute("name", "scriptRunTarget") }.selectItem("Docker")
                textField { byAttribute("name", "scriptContainerRuntime") }.text =
                    "\"" + VmIde.python.toAbsolutePath() + "\" -B \"" + probe.toAbsolutePath() + "\""
                textField { byAttribute("name", "scriptContainerImage") }.text = "owned-image:local"
                assertFalse(x { byAttribute("name", "findRunEnvironments") }.isEnabled())
                x { and(byClass("MainButton"), byAccessibleName("Run")) }.click()
            }
            val console = getRunContentManager(singleProject())
            awaitCondition("The native Docker command and owned cleanup probe finish") {
                result.exists() && inspections.exists() && inspections.readLines().size == 5 &&
                    console.getSelectedContent()?.getProcessHandler()?.isProcessTerminated() == true
            }
            assertEquals("owned native Docker command", result.readText())
            println("Ready: The native Docker editor delivered literal target arguments and completed owned cleanup")
        }
        VmIde.assertNoConsentCrash()
    }
}
