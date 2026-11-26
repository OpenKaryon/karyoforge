package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.Document
import com.intellij.driver.sdk.getHighlights
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class M68kEditorUiTest {
    @Test
    fun editorNavigatesIncludedLabelsRefreshesDiagnosticsAndCommentsAssembly() {
        val fixture = VmIde.fixtures.resolve("m68k")
        val node = fixture.resolve("node.exe")
        val server = fixture.resolve("node_modules/m68k-lsp-server/cli.js")
        require(Files.isRegularFile(node) && Files.isRegularFile(server)) {
            "Build the Motorola 68k GUI fixture with the installed Node executable and server entry point"
        }

        val project = VmIde.project("motorola 68k")
        val caller = project.resolve("main.m68k")
        val source = """
                include "helper.m68k"
            start:
                bsr sample_label
                fmove.x fp0,fp1
        """.trimIndent() + "\n"
        val repaired = source.replace("fmove.x fp0,fp1", "move.l d0,d1")
        caller.writeText(source)
        project.resolve("helper.m68k").writeText("sample_label:\n    moveq #42,d0\n    rts\n")
        project.resolve(".m68krc.json").writeText("""{"processors":["mc68000"],"vasm":{"provideDiagnostics":false}}""")

        val context = VmIde.context("m68k-editor", project)
        context.pluginConfigurator.installPluginFromDir(
            Path.of(System.getProperty("karyoforge.ui.testPlugins")).resolve("lsp4ij"))
        context.paths.configDir.resolve("options/karyoforge-language-packs.xml").writeText("""
            <application>
              <component name="KaryoForgeLanguagePacks">
                <option name="entries"><map>
                  <entry key="m68k"><value><Profile>
                    <option name="enabled" value="true"/>
                    <option name="executable" value="%NODE%"/>
                    <option name="arguments"><list>
                      <option value="%SERVER%"/>
                      <option value="--stdio"/>
                    </list></option>
                  </Profile></value></entry>
                </map></option>
              </component>
            </application>
        """.trimIndent().replace("%NODE%", xmlAttribute(node.toString()))
            .replace("%SERVER%", xmlAttribute(server.toString())))

        context.runIdeWithDriver(runTimeout = 15.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            openOwnedFile(caller)
            lateinit var document: Document
            ideFrame { document = codeEditor().document }
            fun reportsProcessorError() = getHighlights(document).any {
                it.getDescription()?.contains("Unsupported on selected processor") == true
            }
            awaitCondition("The 68000 editor reports the unsupported instruction", 4.minutes) { reportsProcessorError() }
            ideFrame {
                codeEditor {
                    click()
                    moveCaretToOffset(source.indexOf("sample_label") + 2)
                    invokeAction("GotoDeclaration", now = false, component = component)
                }
            }
            awaitCondition("Go to Declaration opens the included label", 2.minutes) {
                var text = ""
                ideFrame { text = codeEditor().text }
                text.startsWith("sample_label:")
            }

            openOwnedFile(caller)
            ideFrame { document = codeEditor().document }
            awaitCondition("The original diagnostic is visible when the caller is reopened", 2.minutes) {
                reportsProcessorError()
            }
            ideFrame {
                codeEditor {
                    text = repaired
                    invokeAction("SaveAll", now = false, component = component)
                }
            }
            awaitCondition("The repaired assembly is saved to disk") {
                Files.readString(caller).replace("\r\n", "\n") == repaired
            }
            awaitCondition("The repaired instruction clears the diagnostic", 3.minutes) { !reportsProcessorError() }
            ideFrame {
                codeEditor {
                    click()
                    moveCaretToOffset(repaired.indexOf("start:") + 2)
                    invokeAction("CommentByLineComment", now = false, component = component)
                }
            }
            awaitCondition("Toggle Line Comment inserts a semicolon on the assembly label") {
                document.getText().lineSequence().any { it.trimStart().startsWith(";") && "start:" in it }
            }
        }
        VmIde.assertNoConsentCrash()
    }

    private fun xmlAttribute(value: String): String =
        value.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
}
