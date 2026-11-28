package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.elements.accessibleTree
import com.intellij.driver.sdk.ui.components.elements.comboBox
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class SlurmRunUiTest {
    @Test
    fun savesSharedHostAndExplicitSchedulerResourcesWithoutSubmitting() {
        val project = VmIde.project("saved Slurm run")
        val context = VmIde.context("slurm-run", project)
        val id = "f194727a-12a8-4f20-9d47-5911bdfca735"
        context.paths.configDir.resolve("options/karyoforge-remote-hosts.xml").writeText("""
            <application><component name="org.openkaryon.karyoforge.remote.hosts">
              <option name="entries"><list><Entry>
                <option name="id" value="$id"/>
                <option name="name" value="Owned scheduler GUI host"/>
                <option name="host" value="slurm-fixture.invalid"/>
                <option name="port" value="22"/>
                <option name="user" value="fixture"/>
                <option name="executable" value="ssh"/>
                <option name="workingDirectory" value="/remote/study"/>
              </Entry></list></option>
            </component></application>
        """.trimIndent())
        context.runIdeWithDriver(runTimeout = 12.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            invokeAction("editRunConfigurations", now = false)
            awaitCondition("The scheduler run editor opens", 2.minutes) {
                ui.dialog({ byTitle("Run/Debug Configurations") }).present()
            }
            ui.dialog({ byTitle("Run/Debug Configurations") }) {
                x { byAccessibleName("Add New Configuration") }.click()
                val types = ui.accessibleTree { byClass("MyTree") }
                val selected = requireNotNull(types.findExpandedPath("KaryoForge Shell pipeline", fullMatch = true))
                types.fixture.selectRow(selected.row)
                textField { byAttribute("name", "shellPipelineCommand") }.shouldBe("The Shell editor is ready", present, 2.minutes)
                textField { byAttribute("name", "shellPipelineCommand") }.text = "python3"
                textField { byAttribute("name", "shellPipelineScript") }.text = "main.py"
                comboBox { byAttribute("name", "scriptRunTarget") }.selectItem("Slurm")
                comboBox { byAttribute("name", "scriptSshProfile") }.selectItem("Owned scheduler GUI host (slurm-fixture.invalid)")
                textField { byAttribute("name", "scriptSshWorkingDirectory") }.text = "/remote/owned batch"
                textField { byAttribute("name", "slurmJobName") }.text = "Owned GUI batch"
                textField { byAttribute("name", "slurmPartition") }.text = "compute"
                textField { byAttribute("name", "slurmTime") }.text = "00:02:00"
                textField { byAttribute("name", "slurmCpus") }.text = "2"
                textField { byAttribute("name", "slurmMemory") }.text = "32M"
                textField { byAttribute("name", "slurmLogs") }.text = "logs/owned"
                x { byAccessibleName("Apply") }.click()
                x { byAccessibleName("Close") }.click()
            }
        }
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val expected = mapOf("runTarget" to "SLURM", "remoteProfileId" to id,
            "remoteWorkingDirectory" to "/remote/owned batch", "slurmName" to "Owned GUI batch",
            "slurmPartition" to "compute", "slurmTime" to "00:02:00", "slurmCpus" to "2",
            "slurmMemory" to "32M", "slurmLogs" to "logs/owned")
        var stored = false
        Files.walk(project).use { files ->
            files.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".xml") }.forEach { file ->
                val nodes = factory.newDocumentBuilder().parse(file.toFile()).getElementsByTagName("configuration")
                for (index in 0 until nodes.length) {
                    val values = mutableMapOf<String, String>()
                    val children = (nodes.item(index) as Element).childNodes
                    for (child in 0 until children.length) {
                        val option = children.item(child) as? Element ?: continue
                        if (option.tagName == "option") values[option.getAttribute("name")] = option.getAttribute("value")
                    }
                    if (expected.all { (key, value) -> values[key] == value }) stored = true
                }
            }
        }
        check(stored) { "RunManager did not persist the shared host and all scheduler resources" }
        VmIde.assertNoConsentCrash()
        println("Ready: The native Slurm editor saved the shared host, remote directory and scheduler resources without submitting")
    }
}
