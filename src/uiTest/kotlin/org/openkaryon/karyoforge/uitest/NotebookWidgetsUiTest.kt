package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Test
import java.awt.event.KeyEvent
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

@Remote("org.openkaryon.karyoforge.notebook.runtime.NotebookRuntimePreferences", plugin = "org.openkaryon.karyoforge")
interface WidgetNotebookRuntimePreference {
    fun select(url: String, path: String)
}

class NotebookWidgetsUiTest {
    @Test
    fun nativeWidgetCallbacksUseTheKernelAndReopeningShowsPassiveSavedState() {
        val project = VmIde.project("notebook widgets")
        val file = project.resolve("widgets.ipynb")
        val source = """
            import ipywidgets as w
            from IPython.display import display
            amount = w.IntSlider(value=2, max=7, description='Amount')
            result = w.Output()
            button = w.Button(description='Read amount')
            def read(event):
                with result:
                    print('Widget callback amount', amount.value)
            button.on_click(read)
            display(w.VBox([amount, button, result]))
        """.trimIndent()
        file.writeText(notebookCells("code" to source))
        VmIde.context("notebook-widgets", project).runIdeWithDriver(runTimeout = 25.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            // The dedicated runtime tests exercise the file chooser. Prepare the owned widget fixture directly.
            val url = "file://" + file.toAbsolutePath().normalize().toString().replace('\\', '/')
            service<WidgetNotebookRuntimePreference>(singleProject()).select(url, VmIde.notebookPython.toString())
            openOwnedFile(file)
            awaitCondition("The notebook uses its owned widget runtime") { notebookUsesPython() }
            ideFrame {
                button { byAccessibleName("Run cell 1") }.click()
                awaitCondition("The cell executes successfully and saves the live widget view", 5.minutes) {
                    val status = notebookStatus()
                    check(!status.startsWith("Notebook execution failed:")) { status }
                    status.contains("finished: ok")
                }
                button { byAccessibleName("Read amount") }.shouldBe("The running kernel enables the widget", { isEnabled() }, 1.minutes)
                val slider = x { and(byClass("JSlider"), byAccessibleName("Amount")) }
                slider.click()
                slider.keyboard { hotKey(KeyEvent.VK_END) }
                button { byAccessibleName("Read amount") }.click()
                awaitCondition("The native output widget shows the callback result", 2.minutes) {
                    xx { byAccessibleName("Saved notebook output") }.list().any { it.nativeDocumentText().contains("Widget callback amount 7") }
                }
            }
            invokeAction("SaveAll")
            awaitCondition("Widget state is written as standard notebook metadata") {
                val content = file.readText()
                content.contains("application/vnd.jupyter.widget-state+json") && content.contains("Widget callback amount 7")
            }
            invokeAction("CloseAllEditors")
            openOwnedFile(file)
            ideFrame {
                button { byAccessibleName("Read amount") }.shouldBe("Stored controls reopen disabled", { !isEnabled() }, 2.minutes)
                x { byAccessibleName("Saved notebook output") }.shouldBe("Saved callback output is still visible", present, 1.minutes)
            }
        }
        VmIde.assertNoConsentCrash()
    }
}
