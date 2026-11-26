package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Remote
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.StringSelectionRef
import com.intellij.driver.sdk.ui.ToolkitRef
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.list
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.time.Duration.Companion.minutes

class WorkflowPaletteUiTest {
    @Test
    fun searchingThePaletteOpensTheExistingNotebookCreationFlow() {
        val project = VmIde.project("workflow palette")
        val notebook = project.resolve("from-palette.ipynb")
        VmIde.context("workflow-palette", project).runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            openOwnedFile(project.resolve("main.py"))
            ideFrame { codeEditor { click() } }
            invokeAction("org.openkaryon.karyoforge.workflowPalette", now = false)
            ui.x { byVisibleText("KaryoForge Workflows") }.shouldBe("Workflow popup is visible", present, 1.minutes)
            val actions = ui.list { and(byClass("MyList"), byAccessibleName("KaryoForge Workflows")) }
            val clipboard = utility(ToolkitRef::class).getDefaultToolkit().getSystemClipboard()
            clipboard.setContents(new(StringSelectionRef::class, "Jupyter Notebook"), null)
            // Use the same native paste action on every Windows keyboard layout.
            withContext(OnDispatcher.EDT) {
                cast(actions.component, WorkflowListComponent::class).getActionMap().get("paste").actionPerformed(null)
            }
            actions.shouldBe("Search leaves only the notebook workflow", { items.size == 1 }, 1.minutes)
            actions.clickItem("New Jupyter Notebook...")
            ui.dialog({ byTitle("New Jupyter Notebook") }) {
                shouldBe("The selected workflow opened the notebook chooser", present, 1.minutes)
                textField { byClass("JTextField") }.text = notebook.fileName.toString()
                pressButton("OK")
            }
            awaitCondition("The chosen workflow creates a notebook in the project") { notebook.exists() }
            assertTrue(notebook.readText().contains("\"nbformat\""))
        }
        VmIde.assertNoConsentCrash()
    }
}

@Remote("javax.swing.JComponent")
internal interface WorkflowListComponent {
    fun getActionMap(): WorkflowActionMap
}

@Remote("javax.swing.ActionMap")
internal interface WorkflowActionMap {
    fun get(key: String): WorkflowSwingAction
}

@Remote("javax.swing.Action")
internal interface WorkflowSwingAction {
    fun actionPerformed(event: WorkflowActionEvent?)
}

@Remote("java.awt.event.ActionEvent")
internal interface WorkflowActionEvent
