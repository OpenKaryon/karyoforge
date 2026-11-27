package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.elements.comboBox
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class RemoteToolsUiTest {
    @Test
    fun opensRemoteToolsAndRetainsTheExplicitDirectoryWithoutConnecting() {
        val context = VmIde.context("remote-tools", VmIde.project("remote tools"))
        context.paths.configDir.resolve("options/karyoforge-remote-hosts.xml").writeText("""
            <application><component name="org.openkaryon.karyoforge.remote.hosts">
              <option name="entries"><list><Entry>
                <option name="id" value="78ca90da-6beb-4f42-9253-81ab475cf938"/>
                <option name="name" value="Owned remote tools host"/>
                <option name="host" value="tools-fixture.invalid"/>
                <option name="port" value="22"/>
                <option name="user" value="fixture"/>
                <option name="executable" value="ssh"/>
                <option name="workingDirectory" value="/remote/study"/>
              </Entry></list></option>
            </component></application>
        """.trimIndent())
        context.runIdeWithDriver(runTimeout = 12.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            invokeAction("org.openkaryon.karyoforge.remote.open", now = false)
            ui.comboBox { byAttribute("name", "remoteHostProfile") }
                .shouldBe("The native Remote tool window opens", present, 2.minutes)
            assertFalse(ui.x { byAttribute("name", "remoteRunSsh") }.isEnabled())
            ui.comboBox { byAttribute("name", "remoteHostProfile") }
                .selectItem("Owned remote tools host (tools-fixture.invalid)")
            assertEquals("/remote/study", ui.textField { byAttribute("name", "remoteWorkingDirectory") }.text)
            assertEquals("python3", ui.textField { byAttribute("name", "remotePythonCommand") }.text)
            assertEquals("Rscript", ui.textField { byAttribute("name", "remoteRCommand") }.text)
            ui.textField { byAttribute("name", "remoteWorkingDirectory") }.text = "/remote/explicit study"
            ui.x { byAttribute("name", "remoteReloadProfiles") }.click()
            assertEquals("/remote/explicit study", ui.textField { byAttribute("name", "remoteWorkingDirectory") }.text)
            for (name in listOf("remoteRunSsh", "remoteProbePython", "remoteProbeR")) {
                assertTrue(ui.x { byAttribute("name", name) }.isEnabled())
            }
            assertFalse(ui.x { byAttribute("name", "remoteStop") }.isEnabled())
        }
        VmIde.assertNoConsentCrash()
        println("Ready: Remote tools selected its shared SSH host and retained the explicit directory without connecting")
    }
}
