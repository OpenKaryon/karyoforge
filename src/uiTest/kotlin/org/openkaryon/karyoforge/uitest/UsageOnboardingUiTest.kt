package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.utility
import com.intellij.driver.sdk.getModules
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.checkBox
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.file.Files
import kotlin.time.Duration.Companion.minutes

class UsageOnboardingUiTest {
    @Test fun firstRunCancelFinishProjectSkipAndRestartPreserveTheirNativeScopes() {
        val project = VmIde.project("usage onboarding")
        Files.writeString(project.resolve("main.nf"), "nextflow.enable.dsl=2\nworkflow {}\n")
        val context = VmIde.context("usage-onboarding", project)
        val settings = context.paths.configDir.resolve("options/karyoforge-usage.xml")
        Files.delete(settings) // This owned scenario deliberately exercises the actual first-run fallback.
        context.runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            awaitCondition("First run offers the native usage wizard", 5.minutes) { ui.dialog({ byTitle("Presets & Modules - KaryoForge") }).present() }
            ui.dialog({ byTitle("Presets & Modules - KaryoForge") }) {
                checkBox { byAccessibleName("Role Software Development") }.check()
                button { byVisibleText("Next") }.click()
                checkBox { byAccessibleName("Module Bioinformatics") }.check()
                button { byVisibleText("Cancel") }.click()
            }
            waitForPythonIndexing(10.minutes)
            val module = getModules(singleProject()).single()
            val originalSdk = utility<ModuleSdkState>().getInstance(module).getSdk()?.getHomePath()
            invokeAction("org.openkaryon.karyoforge.usage.change", now = false)
            awaitCondition("Cancelled onboarding remains explicitly discoverable", 1.minutes) { ui.dialog({ byTitle("Presets & Modules - KaryoForge") }).present() }
            ui.dialog({ byTitle("Presets & Modules - KaryoForge") }) {
                assertTrue(driver.cast(checkBox { byAccessibleName("Role General editing") }.component, SetupToggleState::class).isSelected())
                assertFalse(driver.cast(checkBox { byAccessibleName("Role Software Development") }.component, SetupToggleState::class).isSelected())
                checkBox { byAccessibleName("Role General editing") }.uncheck()
                checkBox { byAccessibleName("Role Software Development") }.check()
                checkBox { byAccessibleName("Role Science & data") }.check()
                button { byVisibleText("Next") }.click()
                assertFalse(driver.cast(checkBox { byAccessibleName("Module Bioinformatics") }.component, SetupToggleState::class).isSelected())
                checkBox { byAccessibleName("Module Databases") }.check()
                checkBox { byAccessibleName("Language Python") }.check()
                checkBox { byAccessibleName("Language Go") }.check()
                button { byVisibleText("Next") }.click()
                x { byAccessibleName("Usage selection preview") }.shouldBe("The preview shows selected workflows and provider requirements", {
                    nativeDocumentText().contains("Python setup") && nativeDocumentText().contains("com.redhat.devtools.lsp4ij")
                }, 1.minutes)
                button { byVisibleText("Back") }.click()
                assertTrue(driver.cast(checkBox { byAccessibleName("Language Go") }.component, SetupToggleState::class).isSelected())
                button { byVisibleText("Next") }.click(); button { byVisibleText("Finish") }.click()
            }
            awaitCondition("Finish saves preferences and closes the wizard", 1.minutes) { !ui.dialog({ byTitle("Presets & Modules - KaryoForge") }).present() }
            assertEquals(originalSdk, utility<ModuleSdkState>().getInstance(module).getSdk()?.getHomePath(), "Preset choice does not configure an interpreter")
            invokeAction("org.openkaryon.karyoforge.usage.project", now = false)
            awaitCondition("A separate project preference transaction opens", 1.minutes) { ui.dialog({ byTitle("Project Presets & Modules - KaryoForge") }).present() }
            ui.dialog({ byTitle("Project Presets & Modules - KaryoForge") }) {
                assertTrue(driver.cast(checkBox { byAccessibleName("Inherit application usage defaults") }.component, SetupToggleState::class).isSelected())
                button { byVisibleText("Skip") }.click()
            }
        }
        val saved = Files.readString(settings)
        assertTrue(saved.contains("COMPLETED")); assertTrue(saved.contains("development")); assertTrue(saved.contains("science-data"))
        assertTrue(saved.contains("python")); assertTrue(saved.contains("go")); assertTrue(saved.contains("databases"))
        context.runIdeWithDriver(runTimeout = 15.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            assertFalse(ui.dialog({ byTitle("Presets & Modules - KaryoForge") }).present(), "Completed onboarding is not offered again")
            invokeAction("org.openkaryon.karyoforge.usage.change", now = false)
            awaitCondition("Application defaults survive a real restart", 1.minutes) { ui.dialog({ byTitle("Presets & Modules - KaryoForge") }).present() }
            ui.dialog({ byTitle("Presets & Modules - KaryoForge") }) {
                assertTrue(driver.cast(checkBox { byAccessibleName("Role Science & data") }.component, SetupToggleState::class).isSelected())
                button { byVisibleText("Next") }.click()
                assertTrue(driver.cast(checkBox { byAccessibleName("Module Databases") }.component, SetupToggleState::class).isSelected())
                assertTrue(driver.cast(checkBox { byAccessibleName("Language Go") }.component, SetupToggleState::class).isSelected())
                button { byVisibleText("Cancel") }.click()
            }
            invokeAction("org.openkaryon.karyoforge.usage.project", now = false)
            awaitCondition("The local common-core override survives independently", 1.minutes) { ui.dialog({ byTitle("Project Presets & Modules - KaryoForge") }).present() }
            ui.dialog({ byTitle("Project Presets & Modules - KaryoForge") }) {
                assertFalse(driver.cast(checkBox { byAccessibleName("Inherit application usage defaults") }.component, SetupToggleState::class).isSelected())
                assertTrue(driver.cast(checkBox { byAccessibleName("Role General editing") }.component, SetupToggleState::class).isSelected())
                button { byVisibleText("Next") }.click()
                assertFalse(driver.cast(checkBox { byAccessibleName("Language Python") }.component, SetupToggleState::class).isSelected())
                assertFalse(driver.cast(checkBox { byAccessibleName("Module Databases") }.component, SetupToggleState::class).isSelected())
                button { byVisibleText("Cancel") }.click()
            }
        }
        VmIde.assertNoConsentCrash()
    }
}
