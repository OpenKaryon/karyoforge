package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Remote
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.VirtualFile
import com.intellij.driver.sdk.ui.components.UiComponent
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.remote.Component
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class EditorFileContextUiTest {
    @Test
    fun previewAndGenomeControlsExposeTheirOwnSourceToNativeFileActions() {
        val project = VmIde.project("native viewer context")
        val csv = project.resolve("table.csv")
        val fasta = project.resolve("reference.fa")
        val csvSource = "id,value\n01,saved\n"
        val fastaSource = ">chr1\nACGT\n"
        csv.writeText(csvSource)
        fasta.writeText(fastaSource)
        VmIde.context("editor-file-context", project).runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            openOwnedFile(csv)
            ideFrame {
                x { byAccessibleName("Preview records") }.shouldBe("The native table is visible", present, 2.minutes).assertSource(csv, "Preview", project)
                button { byVisibleText("Reload preview") }.assertSource(csv, "Preview", project)
                x { byAccessibleName("Preview record details") }.assertSource(csv, "Preview", project)
            }
            openOwnedFile(fasta)
            ideFrame {
                x { byVisibleText("Genome") }.shouldBe("The indexed viewer tab is available", present, 2.minutes).click()
                x { byAccessibleName("Genome locus") }.shouldBe("Genome controls are visible", present, 1.minutes).assertSource(fasta, "Genome", project)
                x { byAccessibleName("Genome tracks") }.assertSource(fasta, "Genome", project)
                button { byVisibleText("Query locus") }.assertSource(fasta, "Genome", project)
                x { byAccessibleName("Genome query status") }.assertSource(fasta, "Genome", project)
            }
            openOwnedFile(csv)
            ideFrame {
                x { byAccessibleName("Preview records") }.shouldBe("The CSV source can be revisited", present, 1.minutes).assertSource(csv, "Preview", project)
            }
            assertEquals(csvSource, csv.readText())
            assertEquals(fastaSource, fasta.readText())
        }
        VmIde.assertNoConsentCrash()
        println("Ready: native file contexts belonged to each Preview and Genome source across tables, details, controls and source switching")
    }
}

private fun UiComponent.assertSource(path: Path, owner: String, project: Path) {
    driver.withContext(OnDispatcher.EDT) {
        val context = utility(ViewerContextSnapshots::class).createAsyncDataContext(component)
        val file = cast(requireNotNull(context.getData("virtualFile")), VirtualFile::class)
        assertTrue(file.getPath().equals(path.toString().replace('\\', '/'), ignoreCase = true))
        val editor = cast(requireNotNull(context.getData("fileEditor")), ViewerContextEditor::class)
        assertEquals(owner, editor.getName())
        assertEquals(file.getPath(), requireNotNull(editor.getFile()).getPath())
        val actualProject = cast(requireNotNull(context.getData("project")), ViewerContextProject::class)
        assertTrue(requireNotNull(actualProject.getBasePath()).equals(project.toString().replace('\\', '/'), ignoreCase = true))
        assertNull(context.getData("editor"))
    }
}

@Remote("com.intellij.openapi.actionSystem.impl.Utils")
private interface ViewerContextSnapshots {
    fun createAsyncDataContext(component: Component): ViewerDataContext
}
@Remote("com.intellij.openapi.actionSystem.DataContext")
private interface ViewerDataContext { fun getData(id: String): ViewerContextValue? }
@Remote("com.intellij.openapi.fileEditor.FileEditor")
private interface ViewerContextEditor {
    fun getName(): String
    fun getFile(): VirtualFile?
}
@Remote("com.intellij.openapi.project.Project")
private interface ViewerContextProject { fun getBasePath(): String? }

@Remote("java.lang.Object")
private interface ViewerContextValue
