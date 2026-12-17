package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.getToolWindow
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.checkBox
import com.intellij.driver.sdk.ui.components.elements.list
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.components.settings.settingsDialog
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

@Remote("com.intellij.openapi.wm.ToolWindow")
private interface UsageWindowState {
    fun isAvailable(): Boolean
    fun hide()
}

@Remote("com.intellij.openapi.wm.ex.ToolWindowEx")
private interface UsageResizableWindow { fun stretchHeight(delta: Int) }

class UsageVisibilityUiTest {
    private fun Driver.windowAvailable(id: String): Boolean = getToolWindow(id)?.let {
        cast(it, UsageWindowState::class).isAvailable()
    } ?: false

    private fun Driver.settings(remote: Boolean, imports: Boolean) {
        invokeAction("ShowSettings", now = false)
        ideFrame {
            settingsDialog {
                openTreeSettingsSection("Tools", "KaryoForge")
                settingsTree.expandPath("Tools", "KaryoForge")
                awaitCondition("The expanded KaryoForge settings subtree finishes loading", 1.minutes) {
                    settingsTree.collectExpandedPaths().any { "KaryoForge" in it.path && it.path.lastOrNull() == "Presets & Modules" }
                }
                val pages = settingsTree.collectExpandedPaths()
                    .filter { "KaryoForge" in it.path }.mapNotNull { it.path.lastOrNull() }
                assertTrue("Presets & Modules" in pages, pages.toString())
                assertEquals(remote, "Remote Hosts" in pages, pages.toString())
                assertEquals(imports, "Build Tool Imports" in pages, pages.toString())
                button { byVisibleText("Cancel") }.click()
            }
        }
    }

    private fun Driver.preferences(role: String, databases: Boolean = false, remote: Boolean = false) {
        invokeAction("org.openkaryon.karyoforge.usage.change", now = false)
        awaitCondition("The shared usage transaction opens", 1.minutes) { ui.dialog({ byTitle("Presets & Modules - KaryoForge") }).present() }
        ui.dialog({ byTitle("Presets & Modules - KaryoForge") }) {
            for (name in listOf("General editing", "Software Development", "Science & data", "ML & AI")) {
                val choice = checkBox { byAccessibleName("Role $name") }
                if (name == role) choice.check() else choice.uncheck()
            }
            button { byVisibleText("Next") }.click()
            checkBox { byAccessibleName("Module Bioinformatics") }.uncheck()
            if (databases) checkBox { byAccessibleName("Module Databases") }.check() else checkBox { byAccessibleName("Module Databases") }.uncheck()
            if (remote) checkBox { byAccessibleName("Module Remote / HPC") }.check() else checkBox { byAccessibleName("Module Remote / HPC") }.uncheck()
            checkBox { byAccessibleName("Module Containers / execution targets") }.uncheck()
            button { byVisibleText("Next") }.click(); button { byVisibleText("Finish") }.click()
        }
        awaitCondition("Preferences apply and close without concrete runtime setup", 1.minutes) { !ui.dialog({ byTitle("Presets & Modules - KaryoForge") }).present() }
    }

    @Test fun commonFilesAndExplicitNotebookExecutionRemainAvailableInEveryRole() {
        val project = VmIde.project("common role capabilities")
        val notes = project.resolve("notes.txt").also { it.writeText("General editing context\n") }
        val csv = project.resolve("data.csv").also { it.writeText("id,value\n0001,owned\n") }
        val markdown = project.resolve("README.md").also { it.writeText("# Common Markdown\n\nLocal content.\n") }
        val fasta = project.resolve("reference.fasta").also { it.writeText(">owned\nACGT\n") }
        val vcf = project.resolve("variants.vcf").also { it.writeText("##fileformat=VCFv4.3\n#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\nchr1\t17\t.\tA\tC\t.\tPASS\tDP=8\n") }
        val notebook = project.resolve("roles.ipynb").also { it.writeText(notebookCells("code" to "counter=globals().get('counter',0)+1\nprint(f'role-count-{counter}')")) }
        val originalNotebook = notebook.readText()
        val context = VmIde.context("usage-common-files", project); VmIde.usage(context)
        context.runIdeWithDriver(runTimeout = 30.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes); openOwnedFile(notes)
            awaitCondition("General editing hides unrelated permanent windows", 2.minutes) {
                !windowAvailable("KaryoForge Databases") && !windowAvailable("KaryoForge Remote")
            }
            invokeAction("org.openkaryon.karyoforge.workflowPalette", now = false)
            val workflowList = ui.list { byClass("MyList") }
            val workflows = workflowList.shouldBe("The common workflow palette is usable", present, 1.minutes).items
            assertTrue(workflows.any { it.startsWith("Set Up Project") }, workflows.toString())
            assertFalse(workflows.any { it.startsWith("New KaryoForge Study") }, workflows.toString())
            assertFalse(workflows.any { it.startsWith("Open Remote Tools") }, workflows.toString())
            assertFalse(workflows.any { it.startsWith("Choose Python Interpreter") }, workflows.toString())
            workflowList.clickItem(workflows.single { it.startsWith("Set Up Project") })
            awaitCondition("The palette opens explicit setup in General editing", 4.minutes) {
                ui.dialog({ byTitle("Set Up Project - KaryoForge") }).present()
            }
            ui.dialog({ byTitle("Set Up Project - KaryoForge") }) { button { byVisibleText("Close") }.click() }
            awaitCondition("Closing explicit setup leaves the editor usable", 1.minutes) {
                !ui.dialog({ byTitle("Set Up Project - KaryoForge") }).present()
            }
            settings(remote = false, imports = false)
            val roles = listOf("General editing", "Software Development", "Science & data", "ML & AI")
            for ((index, role) in roles.withIndex()) {
                preferences(role)
                settings(remote = false, imports = role == "Software Development")
                openOwnedFile(csv)
                ideFrame { x { contains(byVisibleText("CSV records 1–1")) }.shouldBe("CSV stays available in $role", present, 2.minutes) }
                openOwnedFile(markdown)
                ideFrame {
                    x { and(byClass("ActionButton"), byAccessibleName("Editor and Preview")) }.click()
                    codeEditor { assertTrue(text.contains("Common Markdown")) }
                    x { byAttribute("javaclass", "org.intellij.plugins.markdown.ui.preview.jcef.MarkdownJCEFHtmlPanel\$ViewPort") }
                        .shouldBe("The native Markdown preview stays available in $role", present, 1.minutes)
                }
                openOwnedFile(fasta)
                ideFrame { x { contains(byVisibleText("FASTA records 1–1")) }.shouldBe("FASTA stays available in $role", present, 2.minutes) }
                openOwnedFile(vcf)
                ideFrame { x { contains(byVisibleText("VCF records 1–1")) }.shouldBe("VCF stays available in $role", present, 2.minutes) }
                openOwnedFile(notebook)
                if (index == 0) { assertEquals(originalNotebook, notebook.readText()); chooseNotebookPython() }
                ideFrame { button { byVisibleText("Run All") }.click() }
                awaitCondition("Explicit notebook execution retains the same kernel in $role", 2.minutes) {
                    if (!notebookStatus().contains("finished: ok")) false else {
                        invokeAction("SaveAll")
                        notebook.readText().contains("role-count-${index + 1}") && Regex("\"execution_count\"\\s*:\\s*${index + 1}(?=\\s*[,}])").containsMatchIn(notebook.readText())
                    }
                }
                assertFalse(windowAvailable("KaryoForge Databases")); assertFalse(windowAvailable("KaryoForge Remote"))
            }
            openNotebookKernelSettings()
            ideFrame { button { byVisibleText("Shutdown kernel") }.click() }
            awaitCondition("Explicit kernel management stays available after all role changes", 2.minutes) {
                notebookStatus().startsWith("Kernel session closed.") && !ui.button { byVisibleText("Shutdown kernel") }.isEnabled()
            }
        }
        VmIde.assertNoConsentCrash()
    }

    @Test fun disablingDatabaseWorkflowRetainsTheActualConnectionResultsAndControls() {
        val project = VmIde.project("retained database workflow")
        val notes = project.resolve("notes.txt").also { it.writeText("No SQL editor context.\n") }
        val database = project.resolve("owned.sqlite")
        val seed = project.resolve("seed.py").also { it.writeText("import sqlite3,sys\nwith sqlite3.connect(sys.argv[1]) as db:\n    db.execute('CREATE TABLE samples(id INTEGER)')\n    db.execute('INSERT INTO samples VALUES (17)')\n") }
        val process = ProcessBuilder(VmIde.python.toString(), seed.toString(), database.toString()).redirectErrorStream(true).start()
        try { assertTrue(process.waitFor(30, TimeUnit.SECONDS)); assertEquals(0, process.exitValue(), process.inputStream.bufferedReader().readText()) }
        finally { if (process.isAlive) process.destroyForcibly() }
        val context = VmIde.context("usage-database-retention", project); VmIde.usage(context)
        context.runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes); openOwnedFile(notes)
            assertFalse(windowAvailable("KaryoForge Databases")); preferences("General editing", databases = true, remote = true)
            awaitCondition("Explicitly selecting Databases makes its native window available", 1.minutes) { windowAvailable("KaryoForge Databases") }
            settings(remote = true, imports = false)
            invokeAction("ActivateKaryoForgeDatabasesToolWindow", now = false)
            withContext(OnDispatcher.EDT) {
                cast(requireNotNull(getToolWindow("KaryoForge Databases")), UsageResizableWindow::class).stretchHeight(300)
            }
            ideFrame { button { byVisibleText("Add SQLite Source") }.shouldBe("The native source controls are available", present, 1.minutes).click() }
            ui.dialog({ byTitle("Add SQLite Data Source") }) {
                textField { byAccessibleName("Data source name") }.text = "Owned role source"
                textField { byAccessibleName("SQLite database file") }.text = database.toString()
                textField { byAccessibleName("SQLite JDBC JAR") }.text = VmIde.fixtures.resolve("sqlite/driver.jar").toString()
                button { byVisibleText("Save") }.click()
            }
            ideFrame {
                button { byVisibleText("Connect") }.click()
                x { contains(byVisibleText("Connected in read-only mode.")) }.shouldBe("The owned source actually connects", present, 1.minutes)
            }
            preferences("General editing")
            settings(remote = false, imports = false)
            val dock = cast(requireNotNull(getToolWindow("KaryoForge Databases")), UsageWindowState::class)
            withContext(OnDispatcher.EDT) { dock.hide() }
            awaitCondition("A hidden connected window retains its management entry after module-off", 1.minutes) { dock.isAvailable() }
            invokeAction("ActivateKaryoForgeDatabasesToolWindow", now = false)
            ideFrame {
                assertTrue(button { byVisibleText("Disconnect") }.isEnabled())
                textField { byAccessibleName("SQL statement") }.text = "SELECT id FROM samples"
                button { byVisibleText("Run SQL") }.click()
                x { contains(byVisibleText("Page 1 · 1 rows")) }.shouldBe("Query execution survives the preference change", present, 1.minutes)
                val grid = driver.cast(x { byAccessibleName("Database query results") }.component, QueryGrid::class)
                assertEquals("17", grid.getValueAt(0,0))
                button { byVisibleText("Disconnect") }.click()
                x { byVisibleText("Disconnected.") }.shouldBe("Only the explicit disconnect closes the connection", present, 1.minutes)
            }
            withContext(OnDispatcher.EDT) { dock.hide() }
            awaitCondition("The empty hidden database window no longer occupies General editing", 1.minutes) { !dock.isAvailable() }
        }
        VmIde.assertNoConsentCrash()
    }
}
