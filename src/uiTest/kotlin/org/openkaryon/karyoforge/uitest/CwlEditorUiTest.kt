package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Test
import java.awt.event.KeyEvent
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class CwlEditorUiTest {
    @Test
    fun cwlEditorUsesYamlActionsAndRequestsSymbolsFromBenten() {
        val python = VmIde.fixtures.resolve("cwl/python.exe")
        require(Files.isRegularFile(python)) { "Build the CWL fixtures with -PbentenGuiRuntimeDirectory" }
        val project = VmIde.project("cwl editor")
        val cwl = project.resolve("tool.cwl")
        cwl.writeText("""
            cwlVersion: v1.2
            class: CommandLineTool
            baseCommand: echo
            inputs: []
            outputs: []
        """.trimIndent() + "\n")
        val appData = VmIde.root.resolve("cwl-server-appdata").createDirectories()
        val serverLog = appData.resolve("sevenbridges/benten/logs/benten-ls.log")
        // Benten disables propagation of its protocol logger even with --debug.
        val enableWireLog = "import logging; from benten.__main__ import main; " +
            "logging.getLogger('benten.langserver.jsonrpc').propagate = True; main()"

        val context = VmIde.context("cwl-editor", project)
        context.pluginConfigurator.installPluginFromDir(
            Path.of(System.getProperty("karyoforge.ui.testPlugins")).resolve("lsp4ij"))
        context.paths.configDir.resolve("options/karyoforge-language-packs.xml").writeText("""
            <application>
              <component name="KaryoForgeLanguagePacks">
                <option name="entries"><map>
                  <entry key="cwl"><value><Profile>
                    <option name="enabled" value="true"/>
                    <option name="executable" value="%PYTHON%"/>
                    <option name="arguments"><list>
                      <option value="-B"/><option value="-c"/><option value="%WIRE_LOG%"/>
                      <option value="--mode"/><option value="stdio"/><option value="--debug"/>
                    </list></option>
                    <option name="environment"><map><entry key="APPDATA" value="%APPDATA%"/></map></option>
                  </Profile></value></entry>
                </map></option>
              </component>
            </application>
        """.trimIndent().replace("%PYTHON%", xml(python.toString()))
            .replace("%APPDATA%", xml(appData.toString())).replace("%WIRE_LOG%", xml(enableWireLog)))

        context.runIdeWithDriver(runTimeout = 12.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            openOwnedFile(cwl)
            awaitCondition("Benten opens the CWL document", 3.minutes) {
                Files.isRegularFile(serverLog) && Files.readAllLines(serverLog).any {
                    it.contains("Client query: textDocument/didOpen")
                }
            }
            ideFrame {
                codeEditor {
                    click()
                    invokeAction("FileStructurePopup", now = false, component = component)
                }
            }
            val baseCommand = Regex("\"name\"\\s*:\\s*\"baseCommand\"")
            awaitCondition("Benten returns the baseCommand symbol to the editor", 3.minutes) {
                Files.isRegularFile(serverLog) && Files.readAllLines(serverLog).any {
                    it.contains("SEND") && baseCommand.containsMatchIn(it)
                }
            }
            ideFrame {
                codeEditor {
                    click()
                    keyboard { hotKey(KeyEvent.VK_ESCAPE) }
                    moveCaretToOffset(0)
                    invokeAction("CommentByLineComment", now = false, component = component)
                }
            }
            awaitCondition("The CWL editor comments the first line as YAML") {
                var current = ""
                ideFrame { current = codeEditor().text }
                current.lineSequence().first().startsWith("#")
            }
        }
        VmIde.assertNoConsentCrash()
    }

    private fun xml(value: String): String =
        value.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
}
