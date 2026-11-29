package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.comboBox
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.minutes

class StudyCreationUiTest {
    @Test
    fun nativeStudyCreationCancellationAndExistingFolderProtection() {
        val project = VmIde.project("study creation")
        val parent = Files.createDirectory(project.resolve("generated studies"))
        VmIde.context("study-creation", project).runIdeWithDriver(runTimeout = 15.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            fun choose(title: String, name: String, create: Boolean) {
                invokeAction("org.openkaryon.karyoforge.study.new", now = false)
                awaitCondition("The native study chooser is ready", 1.minutes) {
                    ui.dialog({ byTitle("New KaryoForge Study") }).present()
                }
                ui.dialog({ byTitle("New KaryoForge Study") }) {
                    comboBox { and(byClass("JComboBox"), byAccessibleName("Study template")) }.selectItem(title)
                    textField { byAccessibleName("Study parent folder") }.text = parent.toString()
                    textField { byAccessibleName("Study folder name") }.text = name
                    button { byVisibleText(if (create) "Create Study" else "Cancel") }.click()
                }
                awaitCondition("The study chooser closes", 1.minutes) {
                    !ui.dialog({ byTitle("New KaryoForge Study") }).present()
                }
            }
            choose("Sequence QC / Nextflow", "cancelled study", false)
            assertFalse(Files.exists(parent.resolve("cancelled study")))
            for ((title, name, expected) in listOf(
                Triple("Sequence QC / Nextflow", "sequence study", "main.nf"),
                Triple("Variant review / Snakemake", "variant study", "Snakefile"),
                Triple("Expression counts / R", "expression study", "scripts/summary.R")
            )) {
                choose(title, name, true)
                val root = parent.resolve(name)
                awaitCondition("The complete selected study is created", 1.minutes) {
                    Files.isRegularFile(root.resolve(expected)) && Files.isRegularFile(root.resolve("analysis.ipynb")) &&
                        Files.list(root).use { entries -> entries.noneMatch { it.fileName.toString().startsWith(".karyoforge-create-") } }
                }
                assertTrue(Files.readString(root.resolve("README.md")).startsWith("# $title\n"))
                assertFalse(Files.exists(root.resolve("results")))
                assertFalse(Files.exists(root.resolve(".venv")))
                assertFalse(Files.exists(root.resolve(".idea")))
            }
            val root = parent.resolve("sequence study")
            val before = Files.readAllBytes(root.resolve("README.md"))
            choose("Variant review / Snakemake", "sequence study", true)
            awaitCondition("An existing study is refused explicitly", 1.minutes) {
                ui.dialog({ byTitle("Create Study") }).present()
            }
            ui.dialog({ byTitle("Create Study") }) {
                x { byVisibleText("A file or folder with that name already exists.") }.click()
                button { byVisibleText("OK") }.click()
            }
            assertTrue(before.contentEquals(Files.readAllBytes(root.resolve("README.md"))))
            assertFalse(Files.exists(root.resolve("Snakefile")))
        }
        val validation = """
            import json
            from pathlib import Path
            for path in Path('generated studies').glob('*/analysis.ipynb'):
                notebook = json.loads(path.read_text(encoding='utf-8'))
                assert notebook['nbformat'] == 4 and len(notebook['cells']) == 2
                cell = notebook['cells'][1]
                assert cell['cell_type'] == 'code' and cell['outputs'] == [] and cell['execution_count'] is None
            assert len(list(Path('generated studies').glob('*/analysis.ipynb'))) == 3
        """.trimIndent()
        val process = ProcessBuilder(VmIde.python.toString(), "-I", "-c", validation)
            .directory(project.toFile()).redirectErrorStream(true).start()
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS))
            assertEquals(0, process.exitValue(), process.inputStream.bufferedReader().readText())
        } finally { if (process.isAlive) process.destroyForcibly() }
    }
}
