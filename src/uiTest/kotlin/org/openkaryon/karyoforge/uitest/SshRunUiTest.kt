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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class SshRunUiTest {
    @Test
    fun savesTheSharedSshHostAndExplicitRemoteDirectoryWithoutConnecting() {
        val project = VmIde.project("saved SSH run")
        val context = VmIde.context("ssh-run", project)
        val id = "d7eddb34-1bf3-4601-ac13-e0f2a2d5fb20"
        context.paths.configDir.resolve("options/karyoforge-remote-hosts.xml").writeText("""
            <application><component name="org.openkaryon.karyoforge.remote.hosts">
              <option name="entries"><list><Entry>
                <option name="id" value="$id"/>
                <option name="name" value="Owned UI SSH host"/>
                <option name="host" value="ssh-fixture.invalid"/>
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
                textField { byAttribute("name", "shellPipelineCommand") }.text = "python3"
                textField { byAttribute("name", "shellPipelineScript") }.text = "main.py"
                comboBox { byAttribute("name", "scriptRunTarget") }.selectItem("SSH")
                comboBox { byAttribute("name", "scriptSshProfile") }.selectItem("Owned UI SSH host (ssh-fixture.invalid)")
                textField { byAttribute("name", "scriptSshWorkingDirectory") }.text = "/remote/owned study"
                assertFalse(x { byAttribute("name", "findRunEnvironments") }.isEnabled())
                x { byAccessibleName("Apply") }.click()
                x { byAccessibleName("Close") }.click()
            }
        }
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        var stored = false
        Files.walk(project).use { files ->
            files.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".xml") }.forEach { file ->
                val document = factory.newDocumentBuilder().parse(file.toFile())
                val configurations = document.getElementsByTagName("configuration")
                for (index in 0 until configurations.length) {
                    val configuration = configurations.item(index) as Element
                    val options = configuration.childNodes
                    val values = mutableMapOf<String, String>()
                    for (child in 0 until options.length) {
                        val option = options.item(child) as? Element ?: continue
                        if (option.tagName == "option") values[option.getAttribute("name")] = option.getAttribute("value")
                    }
                    if (values["runTarget"] == "SSH" && values["remoteProfileId"] == id &&
                        values["remoteWorkingDirectory"] == "/remote/owned study") stored = true
                }
            }
        }
        check(stored) { "The native RunManager did not save the selected SSH profile and remote directory" }
        VmIde.assertNoConsentCrash()
        println("Ready: The native SSH editor saved its shared profile and remote directory without running a connection")
    }
}
