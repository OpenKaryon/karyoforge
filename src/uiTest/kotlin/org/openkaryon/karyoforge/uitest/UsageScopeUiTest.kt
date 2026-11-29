package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.client.utility
import com.intellij.driver.sdk.*
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.projectIdeFrame
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.checkBox
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.list
import com.intellij.driver.sdk.ui.components.settings.settingsDialog
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

@Remote("com.intellij.openapi.wm.ToolWindow")
private interface ScopedWindowState { fun isAvailable(): Boolean }

/** Two real project frames share application settings but keep independent workspace choices. */
class UsageScopeUiTest {
    private fun workspace(project: Path, role: String, modules: List<String>, languages: List<String> = emptyList()) {
        fun ids(name: String, values: List<String>) = "<$name>" + values.joinToString("") { "<id value=\"$it\"/>" } + "</$name>"
        project.resolve(".idea").createDirectories().resolve("workspace.xml").writeText(
            "<project version=\"4\"><component name=\"org.openkaryon.karyoforge.projectUsage\" version=\"1\" projectOverride=\"true\" onboarding=\"COMPLETED\" migrationReviewed=\"true\">" +
                ids("roles", listOf(role)) + ids("modules", modules) + ids("languages", languages) + "</component></project>")
    }

    private fun Driver.openFixture(project: Project, file: Path) {
        val root = Path.of(project.getBasePath()).toAbsolutePath().normalize()
        val expected = file.toAbsolutePath().normalize()
        require(expected.startsWith(root) && expected.startsWith(VmIde.root.resolve("projects")))
        val relative = root.relativize(expected).joinToString("/") { it.toString() }
        ui.projectIdeFrame(project.getName()) { toFront(); driver.invokeAction("Synchronize", true, component) }
        awaitCondition("The selected project discovers $relative", 1.minutes) { findFile(relative, project) != null }
        openFile(relative, project)
    }

    private fun Driver.available(project: Project, id: String): Boolean {
        val window = utility<ToolWindowManager>().getInstance(project).getToolWindow(id) ?: return false
        return cast(window, ScopedWindowState::class).isAvailable()
    }

    private fun Driver.settings(project: Project, imports: Boolean) {
        ui.projectIdeFrame(project.getName()) {
            toFront(); driver.invokeAction("ShowSettings", false, component)
            settingsDialog {
                openTreeSettingsSection("Tools", "KaryoForge")
                settingsTree.expandPath("Tools", "KaryoForge")
                awaitCondition("The application Settings subtree is loaded for ${project.getName()}", 1.minutes) {
                    settingsTree.collectExpandedPaths().any { it.path.lastOrNull() == "Presets & Modules" }
                }
                val pages = settingsTree.collectExpandedPaths().filter { "KaryoForge" in it.path }.mapNotNull { it.path.lastOrNull() }
                assertFalse("Remote Hosts" in pages, "Project-local Remote / HPC must not change application Settings: $pages")
                assertEquals(imports, "Build Tool Imports" in pages, pages.toString())
                button { byVisibleText("Cancel") }.click()
            }
        }
    }

    private fun Driver.paletteAndProjectDraft(project: Project, study: Boolean, remote: Boolean, inherited: Boolean, general: Boolean) {
        ui.projectIdeFrame(project.getName()) {
            toFront(); driver.invokeAction("org.openkaryon.karyoforge.workflowPalette", false, component)
        }
        val menu = ui.list { and(byClass("MyList"), byAccessibleName("KaryoForge Workflows")) }.shouldBe("The palette belongs to ${project.getName()}", present, 1.minutes)
        val items = menu.items
        assertTrue(items.any { it.startsWith("Set Up Project") }, items.toString())
        assertEquals(study, items.any { it.startsWith("New KaryoForge Study") }, items.toString())
        assertEquals(remote, items.any { it.startsWith("Open Remote Tools") }, items.toString())
        assertFalse(items.any { it.startsWith("Choose Python Interpreter") }, "An unrelated plain-text file must not gain Python setup")
        menu.clickItem(items.single { it.startsWith("Project Presets") })
        awaitCondition("The selected frame opens its own project draft", 1.minutes) {
            ui.dialog({ byTitle("Project Presets & Modules - KaryoForge") }).present()
        }
        ui.dialog({ byTitle("Project Presets & Modules - KaryoForge") }) {
            assertEquals(inherited, driver.cast(checkBox { byAccessibleName("Inherit application usage defaults") }.component, SetupToggleState::class).isSelected())
            assertEquals(general, driver.cast(checkBox { byAccessibleName("Role General editing") }.component, SetupToggleState::class).isSelected())
            button { byVisibleText("Cancel") }.click()
        }
    }

    private fun Driver.applicationRole(project: Project, development: Boolean) {
        ui.projectIdeFrame(project.getName()) {
            toFront(); driver.invokeAction("org.openkaryon.karyoforge.usage.change", false, component)
        }
        awaitCondition("Application defaults are explicitly editable from either frame", 1.minutes) {
            ui.dialog({ byTitle("Presets & Modules - KaryoForge") }).present()
        }
        ui.dialog({ byTitle("Presets & Modules - KaryoForge") }) {
            val general = checkBox { byAccessibleName("Role General editing") }
            val dev = checkBox { byAccessibleName("Role Software Development") }
            if (development) { general.uncheck(); dev.check() } else { general.check(); dev.uncheck() }
            button { byVisibleText("Next") }.click()
            for (name in listOf("Bioinformatics", "Databases", "Remote / HPC", "Containers / execution targets")) {
                assertFalse(driver.cast(checkBox { byAccessibleName("Module $name") }.component, SetupToggleState::class).isSelected())
            }
            button { byVisibleText("Next") }.click(); button { byVisibleText("Finish") }.click()
        }
        awaitCondition("The application transaction finishes", 1.minutes) { !ui.dialog({ byTitle("Presets & Modules - KaryoForge") }).present() }
    }

    @Test fun independentOpenProjectsKeepMenusSettingsAndFilesAcrossFocusAndDefaultChanges() {
        val first = VmIde.project("scoped analysis")
        val second = VmIde.project("scoped frontend")
        Files.delete(second.resolve("main.py"))
        val note = first.resolve("notes.txt").also { it.writeText("Owned plain-text context.\n") }
        val frontend = second.resolve("app.js").also { it.writeText("export const value = 17;\n") }
        second.resolve("package.json").writeText("{\"name\":\"owned-frontend\",\"private\":true}\n")
        val secondNote = second.resolve("notes.txt").also { it.writeText("Another plain-text context.\n") }
        workspace(first, "development", listOf("bioinformatics", "databases"))
        workspace(second, "everyday", listOf("remote-hpc"), listOf("web"))
        val context = VmIde.context("usage-scope", first); VmIde.usage(context)
        context.runIdeWithDriver(runTimeout = 25.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            val a = getOpenProjects().single(); openFixture(a, note)
            ui.projectIdeFrame(a.getName()) { toFront(); driver.invokeAction("OpenFile", false, component) }
            selectFile(second)
            awaitCondition("Both owned projects open in the same IDE", 4.minutes) {
                val trust = ui.button { byVisibleText("Trust Project") }
                if (trust.present()) {
                    assertTrue(ui.x { contains(byVisibleText(second.fileName.toString())) }.present(), "Only the owned fixture may be trusted")
                    val defender = ui.checkBox { contains(byVisibleText("Microsoft Defender exclusions list")) }
                    if (defender.present()) defender.uncheck()
                    trust.click()
                }
                val newWindow = ui.button { byVisibleText("New Window") }
                if (newWindow.present()) newWindow.click()
                getOpenProjects().size == 2
            }
            val b = getOpenProjects().single { Path.of(it.getBasePath()).toAbsolutePath().normalize() == second.toAbsolutePath().normalize() }
            awaitCondition("Each actual project finishes indexing", 4.minutes) {
                listOf(a, b).all { it.isInitialized() && !service<DumbService>(it).isDumb() }
            }
            openFixture(b, secondNote)
            awaitCondition("Window entries follow each local workspace", 1.minutes) {
                available(a, "KaryoForge Databases") && !available(a, "KaryoForge Remote") &&
                    !available(b, "KaryoForge Databases") && available(b, "KaryoForge Remote")
            }
            for (project in listOf(a, b, a, b)) {
                paletteAndProjectDraft(project, study = project == a, remote = project == b, inherited = false, general = project == b)
                settings(project, imports = false)
            }
            ui.projectIdeFrame(a.getName()) { toFront(); driver.invokeAction("org.openkaryon.karyoforge.usage.project", false, component) }
            ui.dialog({ byTitle("Project Presets & Modules - KaryoForge") }) {
                checkBox { byAccessibleName("Inherit application usage defaults") }.check()
                button { byVisibleText("Next") }.click(); button { byVisibleText("Next") }.click(); button { byVisibleText("Finish") }.click()
            }
            awaitCondition("Restoring inheritance affects only the first project", 1.minutes) {
                !available(a, "KaryoForge Databases") && available(b, "KaryoForge Remote")
            }
            paletteAndProjectDraft(a, study = false, remote = false, inherited = true, general = true)
            paletteAndProjectDraft(b, study = false, remote = true, inherited = false, general = true)
            applicationRole(b, development = true)
            settings(a, imports = true); settings(b, imports = true)
            paletteAndProjectDraft(a, study = false, remote = false, inherited = true, general = false)
            paletteAndProjectDraft(b, study = false, remote = true, inherited = false, general = true)
            openFixture(b, frontend)
            ui.projectIdeFrame(b.getName()) {
                toFront(); val source = codeEditor(); assertTrue(source.text.contains("export const value = 17"))
                source.text += "// Owned GUI edit\n"; driver.invokeAction("SaveAll", true, component)
            }
            awaitCondition("The frontend source remains editable and saveable", 1.minutes) { frontend.readText().contains("// Owned GUI edit") }
            openFixture(b, secondNote)
            applicationRole(a, development = false)
            settings(a, imports = false); settings(b, imports = false)
            paletteAndProjectDraft(b, study = false, remote = true, inherited = false, general = true)
            assertEquals("Owned plain-text context.\n", note.readText())
            assertEquals(2, getOpenProjects().size)
            ui.projectIdeFrame(b.getName()) { toFront(); closeProject() }
            awaitCondition("Closing the frontend project leaves the analysis project open", 1.minutes) {
                getOpenProjects().singleOrNull()?.getBasePath() == a.getBasePath()
            }
        }
        VmIde.assertNoConsentCrash()
    }
}
