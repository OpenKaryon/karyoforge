package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Remote
import com.intellij.driver.client.utility
import com.intellij.driver.sdk.getModules
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.checkBox
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.minutes

@Remote("javax.swing.AbstractButton")
interface SetupToggleState { fun isSelected(): Boolean }

class ProjectSetupUiTest {
    @Test
    fun explicitSetupCanBeCancelledAppliedAndReopenedWithoutChangingUnselectedServers() {
        val project = VmIde.project("project setup")
        val prefix = project.resolve("selected runtime")
        val creation = ProcessBuilder(VmIde.python.toString(), "-m", "venv", "--without-pip", prefix.toString())
            .redirectErrorStream(true).start()
        try {
            assertTrue(creation.waitFor(90, TimeUnit.SECONDS))
            assertEquals(0, creation.exitValue(), creation.inputStream.bufferedReader().readText())
        } finally { if (creation.isAlive) creation.destroyForcibly() }
        val executable = prefix.resolve("Scripts/python.exe")
        val starts = project.resolve("selected-runtime-starts.txt")
        val site = prefix.resolve("Lib/site-packages/sitecustomize.py")
        Files.writeString(site, "from pathlib import Path\nwith Path(${pythonString(starts)}).open('a', encoding='utf-8') as stream:\n    stream.write('selected runtime started\\n')\n")
        val proof = ProcessBuilder(executable.toString(), "-I", "-c", "pass").redirectErrorStream(true).start()
        try {
            assertTrue(proof.waitFor(20, TimeUnit.SECONDS)); assertEquals(0, proof.exitValue(), proof.inputStream.bufferedReader().readText())
            assertTrue(Files.isRegularFile(starts))
        } finally { if (proof.isAlive) proof.destroyForcibly() }
        Files.delete(starts)
        Files.writeString(project.resolve("main.nf"), "nextflow.enable.dsl=2\nworkflow {}\n")
        Files.writeString(project.resolve("go.mod"), "module example.org/owned\n")
        val context = VmIde.context("project-setup", project)
        context.pluginConfigurator.installPluginFromDir(Path.of(System.getProperty("karyoforge.ui.testPlugins")).resolve("lsp4ij"))
        context.runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            val module = getModules(singleProject()).single()
            val initialSdk = utility<ModuleSdkState>().getInstance(module).getSdk()?.getHomePath()
            assertFalse(Files.exists(starts), "Opening a project does not start its explicitly selected runtime")
            invokeAction("org.openkaryon.karyoforge.setup.project", now = false)
            awaitCondition("Explicit project assessment opens its native dialog", 4.minutes) { ui.dialog({ byTitle("Set Up Project - KaryoForge") }).present() }
            ui.dialog({ byTitle("Set Up Project - KaryoForge") }) {
                x { byAccessibleName("Project setup evidence Nextflow") }.shouldBe("Nextflow filename evidence is visible", present, 1.minutes)
                x { byAccessibleName("Project setup evidence Go") }.shouldBe("Go marker evidence is visible", present, 1.minutes)
                textField { byAccessibleName("Setup Python executable") }.text = executable.toString()
                checkBox { byVisibleText("Configure Python") }.check()
                checkBox { byVisibleText("Offer project setup when opening projects") }.uncheck()
                button { byVisibleText("Close") }.click()
            }
            awaitCondition("Closing discards the setup draft", 1.minutes) { !ui.dialog({ byTitle("Set Up Project - KaryoForge") }).present() }
            assertEquals(initialSdk, utility<ModuleSdkState>().getInstance(module).getSdk()?.getHomePath())
            assertFalse(Files.exists(starts), "Typing an interpreter and closing does not execute it")
            invokeAction("org.openkaryon.karyoforge.setup.project", now = false)
            awaitCondition("The explicit setup dialog can be reopened", 4.minutes) { ui.dialog({ byTitle("Set Up Project - KaryoForge") }).present() }
            ui.dialog({ byTitle("Set Up Project - KaryoForge") }) {
                val offer = checkBox { byVisibleText("Offer project setup when opening projects") }
                assertTrue(driver.cast(offer.component, SetupToggleState::class).isSelected(), "Close did not save the unchecked offer preference")
                textField { byAccessibleName("Setup Python executable") }.text = executable.toString()
                checkBox { byVisibleText("Configure Python") }.check()
                checkBox { byVisibleText("Offer project setup when opening projects") }.uncheck()
                button { byVisibleText("Apply Selected") }.click()
            }
            awaitCondition("Apply finishes and closes the native dialog", 4.minutes) { !ui.dialog({ byTitle("Set Up Project - KaryoForge") }).present() }
            awaitModuleInterpreter(project, executable)
            assertTrue(Files.exists(starts), "Native SDK setup starts only the explicitly chosen runtime after Apply")
            assertInterpreter(project, executable, "project_setup")
            invokeAction("org.openkaryon.karyoforge.setup.project", now = false)
            awaitCondition("Applied setup can be reviewed", 4.minutes) { ui.dialog({ byTitle("Set Up Project - KaryoForge") }).present() }
            ui.dialog({ byTitle("Set Up Project - KaryoForge") }) {
                x { byAccessibleName("Project setup status Nextflow") }.shouldBe("Unselected Nextflow settings remain unconfigured", { nativeDocumentText().contains("Choose an existing Java") }, 1.minutes)
                button { byVisibleText("Close") }.click()
            }
        }
        Files.writeString(context.paths.configDir.resolve("disabled_plugins.txt"), "com.redhat.devtools.lsp4ij\n")
        context.runIdeWithDriver(runTimeout = 15.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes); awaitModuleInterpreter(project, executable)
            invokeAction("org.openkaryon.karyoforge.setup.project", now = false)
            awaitCondition("Explicit setup remains available with startup offers disabled", 4.minutes) { ui.dialog({ byTitle("Set Up Project - KaryoForge") }).present() }
            ui.dialog({ byTitle("Set Up Project - KaryoForge") }) {
                val offer = checkBox { byVisibleText("Offer project setup when opening projects") }
                assertFalse(driver.cast(offer.component, SetupToggleState::class).isSelected(), "Apply persisted the startup offer preference")
                x { byAccessibleName("Project setup status Python") }.shouldBe("The ready interpreter is reported", { nativeDocumentText().contains("already have ready Python") }, 1.minutes)
                x { byAccessibleName("Project setup status Nextflow") }.shouldBe("Core setup survives an actually disabled optional LSP plugin", { nativeDocumentText().contains("Enable LSP4IJ") }, 1.minutes)
                x { byAccessibleName("Project setup status Go") }.shouldBe("Go retains optional-plugin guidance", { nativeDocumentText().contains("Enable LSP4IJ") }, 1.minutes)
                button { byVisibleText("Close") }.click()
            }
        }
        VmIde.assertNoConsentCrash()
    }
}
