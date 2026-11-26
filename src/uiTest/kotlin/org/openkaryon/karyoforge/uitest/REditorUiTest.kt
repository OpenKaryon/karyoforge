package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Test
import java.awt.event.KeyEvent
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class REditorUiTest {
    @Test
    fun sourceNavigationUsesTheInstalledNativeREditor() {
        val project = VmIde.project("r editor")
        val script = project.resolve("main.R")
        val source = "source('labels.R')\nsample_label('north')"
        script.writeText(source)
        project.resolve("labels.R").writeText("sample_label <- function(site) paste('Sample', site)\n")
        val provider = Path.of(System.getProperty("karyoforge.ui.testPlugins")).resolve("r-plugin")
        require(Files.isDirectory(provider.resolve("lib"))) {
            "Build the R editor GUI fixture with -PrEditorGuiTests=true"
        }
        val context = VmIde.context("r-editor", project)
        context.pluginConfigurator.installPluginFromDir(provider)
        context.runIdeWithDriver(runTimeout = 15.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            openOwnedFile(script)
            fun editorText(): String {
                var text = ""
                ideFrame { text = codeEditor().text }
                return text
            }
            awaitCondition("The native editor displays the R caller") {
                editorText().trim() == source
            }
            ideFrame {
                val editor = codeEditor()
                editor.click()
                editor.keyboard {
                    hotKey(KeyEvent.VK_CONTROL, KeyEvent.VK_END)
                    hotKey(KeyEvent.VK_HOME)
                    hotKey(KeyEvent.VK_RIGHT)
                }
            }
            invokeAction("GotoDeclaration")
            awaitCondition("Go to Declaration opens the sourced R function", 2.minutes) {
                editorText().contains("sample_label <- function(site)")
            }
        }
        VmIde.assertNoConsentCrash()
    }
}
