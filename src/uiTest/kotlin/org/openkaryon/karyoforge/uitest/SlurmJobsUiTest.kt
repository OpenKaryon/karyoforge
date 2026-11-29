package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Remote
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.getToolWindow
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
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class SlurmJobsUiTest {
    @Test
    fun restoresHistoryAndEditsAnExplicitSubmissionWithoutConnecting() {
        val project = VmIde.project("saved scheduler history")
        SlurmJobsUiTest::class.java.getResourceAsStream("/slurm-workspace.xml").use { fixture ->
            requireNotNull(fixture) { "Missing the native-verified workspace fixture" }
            Files.copy(fixture, project.resolve(".idea").createDirectories().resolve("workspace.xml"))
        }
        val context = VmIde.context("slurm-jobs", project)
        VmIde.usage(context) // Saved job ownership keeps controls reachable with every optional module off.
        context.paths.configDir.resolve("options/karyoforge-remote-hosts.xml").writeText("""
            <application><component name="org.openkaryon.karyoforge.remote.hosts">
              <option name="entries"><list><Entry>
                <option name="id" value="73ac3f8e-70a6-4614-899a-946181502458"/>
                <option name="name" value="Owned saved scheduler GUI host"/>
                <option name="host" value="jobs-fixture.invalid"/>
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
            ui.x { byVisibleText("Slurm jobs") }.shouldBe("The Slurm jobs tab is registered", present, 2.minutes).click()
            ui.comboBox { byAttribute("name", "slurmHostProfile") }
                .shouldBe("The native scheduler panel is visible", present, 2.minutes)
            val dock = cast(requireNotNull(getToolWindow("KaryoForge Remote")), ResizableSlurmJobsWindow::class)
            withContext(OnDispatcher.EDT) { dock.stretchHeight(220) }
            val grid = cast(ui.x { byAttribute("name", "slurmJobsTable") }.component, SlurmHistoryGrid::class)
            assertEquals(1, grid.getRowCount())
            assertEquals("81", grid.getValueAt(0, 0))
            assertEquals("Owned historical batch", grid.getValueAt(0, 2))
            assertEquals("UNKNOWN", grid.getValueAt(0, 3))
            assertFalse(ui.x { byAttribute("name", "slurmSubmit") }.isEnabled())
            assertFalse(ui.x { byAttribute("name", "slurmRefresh") }.isEnabled())
            withContext(OnDispatcher.EDT) { grid.setRowSelectionInterval(0, 0) }
            for (id in listOf("slurmRefresh", "slurmCancel", "slurmReadLogs")) {
                assertTrue(ui.x { byAttribute("name", id) }.isEnabled())
            }
            ui.comboBox { byAttribute("name", "slurmHostProfile") }
                .selectItem("Owned saved scheduler GUI host (jobs-fixture.invalid)")
            ui.textField { byAttribute("name", "slurmRemoteDirectory") }.text = "/remote/explicit GUI study"
            ui.textField { byAttribute("name", "slurmCommand") }.text = "python3 --version"
            ui.textField { byAttribute("name", "slurmSubmitName") }.text = "Owned GUI submission"
            ui.textField { byAttribute("name", "slurmSubmitPartition") }.text = "compute"
            ui.textField { byAttribute("name", "slurmSubmitTime") }.text = "00:02:00"
            ui.textField { byAttribute("name", "slurmSubmitCpus") }.text = "2"
            ui.textField { byAttribute("name", "slurmSubmitMemory") }.text = "32M"
            ui.textField { byAttribute("name", "slurmSubmitLogs") }.text = "logs/owned GUI"
            ui.x { byAttribute("name", "slurmReloadProfiles") }.click()
            assertEquals("/remote/explicit GUI study", ui.textField { byAttribute("name", "slurmRemoteDirectory") }.text)
            assertEquals("2", ui.textField { byAttribute("name", "slurmSubmitCpus") }.text)
            assertEquals("81a215d2-a73a-48e8-8410-05fcb2189211", grid.getValueAt(0, 5))
            assertTrue(ui.x { byAttribute("name", "slurmSubmit") }.isEnabled())
            assertFalse(ui.x { byAttribute("name", "slurmStop") }.isEnabled())
        }
        VmIde.assertNoConsentCrash()
        println("Ready: Slurm jobs restored local history, retained its selected receipt and edited submission controls without connecting")
    }
}

@Remote("javax.swing.JTable")
private interface SlurmHistoryGrid {
    fun getRowCount(): Int
    fun getValueAt(row: Int, column: Int): String
    fun setRowSelectionInterval(start: Int, end: Int)
}

@Remote("com.intellij.openapi.wm.ex.ToolWindowEx")
private interface ResizableSlurmJobsWindow {
    fun stretchHeight(delta: Int)
}
