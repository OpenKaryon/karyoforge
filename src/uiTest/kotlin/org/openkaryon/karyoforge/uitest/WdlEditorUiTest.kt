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

class WdlEditorUiTest {
    @Test
    fun wdlEditorNavigatesImportedTaskAndPullsFreshDiagnosticsAfterEdits() {
        val executable = VmIde.fixtures.resolve("wdl/sprocket.exe")
        require(Files.isRegularFile(executable)) { "Build the WDL GUI fixture with -PsprocketExecutable" }

        val project = VmIde.project("wdl editor")
        val caller = project.resolve("workflow.wdl")
        val initial = """
            version 1.1

            import "provider.wdl" as provider

            workflow sample_workflow {
                call provider.compose
                output {
                    String greeting = missing_name
                }
            }
        """.trimIndent() + "\n"
        caller.writeText(initial)
        project.resolve("provider.wdl").writeText("""
            version 1.1

            task compose {
                command <<<
                    echo "hello"
                >>>
                output {
                    String message = read_string(stdout())
                }
            }
        """.trimIndent() + "\n")

        val context = VmIde.context("wdl-editor", project)
        context.pluginConfigurator.installPluginFromDir(
            Path.of(System.getProperty("karyoforge.ui.testPlugins")).resolve("lsp4ij"))
        val xmlPath = executable.toString().replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
        context.paths.configDir.resolve("options/karyoforge-language-packs.xml").writeText("""
            <application>
              <component name="KaryoForgeLanguagePacks">
                <option name="entries"><map>
                  <entry key="wdl"><value><Profile>
                    <option name="enabled" value="true"/>
                    <option name="executable" value="%SPROCKET%"/>
                    <option name="arguments"><list>
                      <option value="analyzer"/><option value="--stdio"/>
                    </list></option>
                  </Profile></value></entry>
                </map></option>
              </component>
            </application>
        """.trimIndent().replace("%SPROCKET%", xmlPath))

        context.runIdeWithDriver(runTimeout = 17.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            openOwnedFile(caller)
            lateinit var document: Document
            ideFrame { document = codeEditor().document }
            fun reports(marker: String) = getHighlights(document).any {
                it.getDescription()?.contains(marker) == true
            }
            fun editAndSave(text: String) {
                ideFrame {
                    codeEditor {
                        this.text = text
                        invokeAction("SaveAll", now = false, component = component)
                    }
                }
                awaitCondition("The edited workflow is saved") {
                    Files.readString(caller).replace("\r\n", "\n") == text
                }
            }

            awaitCondition("Sprocket reports the initial unknown name", 4.minutes) { reports("missing_name") }
            ideFrame {
                codeEditor {
                    click()
                    moveCaretToOffset(initial.indexOf("compose") + 2)
                    invokeAction("GotoDeclaration", now = false, component = component)
                }
            }
            awaitCondition("Go to Declaration opens the imported WDL task", 2.minutes) {
                var text = ""
                ideFrame { text = codeEditor().text }
                text.contains("task compose")
            }

            openOwnedFile(caller)
            ideFrame { document = codeEditor().document }
            awaitCondition("The original diagnostic is visible after reopening", 2.minutes) { reports("missing_name") }
            editAndSave(initial.replace("missing_name", "missing_output"))
            awaitCondition("The editor replaces the old diagnostic with a new pull result", 3.minutes) {
                reports("missing_output") && !reports("missing_name")
            }
            editAndSave(initial.replace("missing_name", "compose.message"))
            awaitCondition("The repaired workflow clears the second diagnostic", 3.minutes) { !reports("missing_output") }
        }
        VmIde.assertNoConsentCrash()
    }
}
