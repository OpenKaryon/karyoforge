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

class HaskellEditorUiTest {
    @Test
    fun haskellEditorClearsARepairedDiagnosticAndNavigatesAnImport() {
        val fixture = VmIde.fixtures.resolve("haskell")
        val wrapper = fixture.resolve("hls/haskell-language-server-wrapper.exe")
        val ghc = fixture.resolve("ghc/bin")
        require(Files.isRegularFile(wrapper) && Files.isRegularFile(ghc.resolve("ghc.exe"))) {
            "Build the Haskell GUI bundle with the HLS wrapper, versioned server and matching GHC"
        }
        val project = VmIde.project("haskell editor")
        val caller = project.resolve("Main.hs")
        val greeting = project.resolve("Greeting.hs")
        val initial = """
            module Main where

            import Greeting (greet)

            main :: IO ()
            main = putStrLn (greet "KaryoForge") >> print missingValue
        """.trimIndent() + "\n"
        val fixed = initial.replace(" >> print missingValue", "")
        caller.writeText(initial)
        greeting.writeText("""
            module Greeting (greet) where

            greet :: String -> String
            greet name = "Hello " ++ name
        """.trimIndent() + "\n")
        project.resolve("hie.yaml").writeText("cradle:\n  direct:\n    arguments: [-i.]\n")

        val context = VmIde.context("haskell-editor", project)
        context.pluginConfigurator.installPluginFromDir(
            Path.of(System.getProperty("karyoforge.ui.testPlugins")).resolve("lsp4ij"))
        val searchPath = "${wrapper.parent};$ghc;${System.getenv("PATH")}"
        context.paths.configDir.resolve("options/karyoforge-language-packs.xml").writeText("""
            <application>
              <component name="KaryoForgeLanguagePacks">
                <option name="entries"><map>
                  <entry key="haskell"><value><Profile>
                    <option name="enabled" value="true"/>
                    <option name="executable" value="${xml(wrapper.toString())}"/>
                    <option name="arguments"><list><option value="--lsp"/></list></option>
                    <option name="environment"><map>
                      <entry key="Path" value="${xml(searchPath)}"/>
                      <entry key="XDG_CACHE_HOME" value="${xml(VmIde.root.resolve("hls-cache").toString())}"/>
                    </map></option>
                  </Profile></value></entry>
                </map></option>
              </component>
            </application>
        """.trimIndent())

        context.runIdeWithDriver(runTimeout = 12.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            openOwnedFile(caller)
            lateinit var document: Document
            ideFrame { document = codeEditor().document }
            fun hasDiagnostic() = getHighlights(document).any {
                it.getDescription()?.contains("missingValue") == true
            }

            awaitCondition("The Haskell editor displays the unresolved identifier", 4.minutes) { hasDiagnostic() }
            ideFrame {
                codeEditor {
                    text = fixed
                    invokeAction("SaveAll", now = false, component = component)
                }
            }
            awaitCondition("The Haskell editor saves the repair and clears its diagnostic", 2.minutes) {
                Files.readString(caller).replace("\r\n", "\n") == fixed && !hasDiagnostic()
            }
            ideFrame {
                codeEditor {
                    click()
                    moveCaretToOffset(fixed.indexOf("greet \"") + 2)
                    invokeAction("GotoDeclaration", now = false, component = component)
                }
            }
            awaitCondition("Go to Declaration opens the imported Haskell module", 2.minutes) {
                var text = ""
                ideFrame { text = codeEditor().text }
                text.startsWith("module Greeting")
            }
        }
        VmIde.assertNoConsentCrash()
    }

    private fun xml(value: String): String =
        value.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
}
