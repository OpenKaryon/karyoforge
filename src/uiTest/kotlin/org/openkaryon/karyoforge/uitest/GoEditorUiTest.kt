package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Remote
import com.intellij.driver.sdk.Document
import com.intellij.driver.sdk.getHighlights
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Test
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class GoEditorUiTest {
    @Test
    fun installedGoplsReportsAnErrorAndNavigatesToTheOtherFile() {
        val fixture = VmIde.fixtures.resolve("go")
        val executable = fixture.resolve("gopls.exe")
        val toolchain = fixture.resolve("toolchain")
        require(Files.isRegularFile(executable) && Files.isRegularFile(toolchain.resolve("bin/go.exe"))) {
            "Build the Go GUI fixture with -PgoplsExecutable and -PgoGuiToolchainDirectory"
        }
        val project = VmIde.project("go editor")
        val caller = project.resolve("main.go")
        val unknown = "missingGoFixture"
        val source = "package main\n\nfunc main() {\n\tprintln(sample())\n}\n"
        val invalid = source.replace("sample()", "$unknown()")
        caller.writeText(invalid)
        project.resolve("sample.go").writeText("package main\n\nfunc sample() int { return 42 }\n")
        project.resolve("go.mod").writeText("module example.com/karyoforge/editor\n\ngo 1.26.0\n")

        val context = VmIde.context("go-editor", project)
        context.pluginConfigurator.installPluginFromDir(
            java.nio.file.Path.of(System.getProperty("karyoforge.ui.testPlugins")).resolve("lsp4ij"))
        val caches = Files.createTempDirectory(VmIde.root, "go-caches-")
        val environment = mapOf(
            "PATH" to "${toolchain.resolve("bin")};${System.getenv("PATH").orEmpty()}",
            "GOROOT" to toolchain.toString(),
            "GOTOOLCHAIN" to "local",
            "GOPROXY" to "off",
            "GOSUMDB" to "off",
            "GOENV" to "off",
            "GOWORK" to "off",
            "GOTELEMETRY" to "off",
            "GOCACHE" to caches.resolve("build").toString(),
            "GOMODCACHE" to caches.resolve("modules").toString(),
            "GOPATH" to caches.resolve("gopath").toString(),
            "GOPLSCACHE" to caches.resolve("gopls").toString()
        ).entries.joinToString("\n") { (name, value) ->
            """<entry key="$name" value="${xmlAttribute(value)}"/>"""
        }
        context.paths.configDir.resolve("options/karyoforge-language-packs.xml").writeText("""
            <application>
              <component name="KaryoForgeLanguagePacks">
                <option name="entries">
                  <map>
                    <entry key="go">
                      <value>
                        <Profile>
                          <option name="enabled" value="true"/>
                          <option name="executable" value="${xmlAttribute(executable.toString())}"/>
                          <option name="arguments"><list><option value="serve"/></list></option>
                          <option name="environment"><map>$environment</map></option>
                        </Profile>
                      </value>
                    </entry>
                  </map>
                </option>
              </component>
            </application>
        """.trimIndent())

        context.runIdeWithDriver(runTimeout = 15.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            openOwnedFile(caller)
            lateinit var document: Document
            ideFrame { document = codeEditor().document }
            awaitCondition("The native editor opens the Go caller") { document.getText() == invalid }
            awaitCondition("LSP4IJ finishes scanning the Go workspace", 5.minutes) {
                !utility(GoEditorIndexing::class).isIndexingAll()
            }
            fun hasDiagnostic(): Boolean = getHighlights(document).any { it.getDescription()?.contains(unknown) == true }
            awaitCondition("The installed gopls reports the undefined function", 5.minutes) { hasDiagnostic() }
            ideFrame {
                codeEditor {
                    text = source
                    click()
                    moveCaretToOffset(source.indexOf("sample()") + 2)
                }
            }
            awaitCondition("The editor clears the gopls diagnostic after the edit") { !hasDiagnostic() }
            ideFrame { codeEditor { invokeAction("GotoDeclaration", now = false, component = component) } }
            awaitCondition("Go to Declaration opens the sibling Go file", 2.minutes) {
                var text = ""
                ideFrame { text = codeEditor().text }
                text.contains("func sample() int")
            }
        }
        VmIde.assertNoConsentCrash()
    }

    private fun xmlAttribute(value: String): String =
        value.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
}

@Remote("com.redhat.devtools.lsp4ij.client.indexing.ProjectIndexingManager", plugin = "com.redhat.devtools.lsp4ij")
interface GoEditorIndexing {
    fun isIndexingAll(): Boolean
}
