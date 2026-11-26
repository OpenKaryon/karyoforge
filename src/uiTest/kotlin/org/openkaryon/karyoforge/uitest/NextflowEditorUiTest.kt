package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.sdk.Document
import com.intellij.driver.sdk.getHighlights
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class NextflowEditorUiTest {
    @Test
    fun goToDeclarationOpensAnIncludedScriptInTheStandaloneIde() {
        val project = VmIde.project("nextflow editor")
        val script = project.resolve("main.nf")
        val source = """
            include { label } from './labels'

            workflow MAIN {
                println label('sample')
            }

            workflow {
                MAIN()
            }
        """.trimIndent()
        val missingFunction = "missing_nextflow_fixture"
        val original = source.replace("println label(", "println $missingFunction(")
        script.writeText(original + "\n")
        project.resolve("labels.nf").writeText("def label(String name) {\n    return name.toUpperCase()\n}\n")
        val provider = Path.of(System.getProperty("karyoforge.ui.testPlugins")).resolve("lsp4ij")
        val server = VmIde.fixtures.resolve("nextflow/server.jar")
        require(Files.isDirectory(provider.resolve("lib")) && Files.isRegularFile(server)) {
            "Build the Nextflow GUI fixture with -PnextflowServerJar=<path>"
        }
        val context = VmIde.context("nextflow-editor", project)
        context.pluginConfigurator.installPluginFromDir(provider)
        val executable = Path.of(System.getProperty("karyoforge.ui.ide")).resolve("jbr/bin/java.exe")
        val command = "\"$executable\" -Xmx384m -jar \"$server\""
        val escaped = command.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
        context.paths.configDir.resolve("options/karyoforge-nextflow.xml").writeText("""
            <application>
                <component name="KaryoForgeNextflow">
                    <option name="command" value="$escaped"/>
                </component>
            </application>
        """.trimIndent())

        context.runIdeWithDriver(runTimeout = 15.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            openOwnedFile(script)
            fun editorText(): String {
                var text = ""
                ideFrame { text = codeEditor().text }
                return text
            }
            awaitCondition("The native editor displays the Nextflow script") {
                editorText().trim() == original
            }
            // LSP4IJ gates requests on its scanning state in addition to IntelliJ's smart mode.
            awaitCondition("LSP4IJ reports that workspace indexing has finished", 8.minutes) {
                !utility(NextflowProjectIndexing::class).isIndexingAll()
            }
            service<NextflowLanguageServerManager>(singleProject()).start("org.openkaryon.karyoforge.nextflow")
            val ideaLog = context.paths.testHome.resolve("log/idea.log")
            awaitCondition("The official Nextflow server finishes initializing its workspace", 4.minutes) {
                Files.isRegularFile(ideaLog) && Files.lines(ideaLog).use { lines ->
                    lines.anyMatch { it.contains("Progress indicator:finished:KaryoForge Nextflow: Initializing") }
                }
            }
            lateinit var document: Document
            ideFrame { document = codeEditor().document }
            fun hasMissingFunctionDiagnostic(): Boolean =
                getHighlights(document).any { it.getDescription()?.contains(missingFunction) == true }
            awaitCondition("Nextflow diagnostics reach the native editor", 3.minutes) {
                hasMissingFunctionDiagnostic()
            }

            val callOffset = source.indexOf("label('sample')") + 2
            ideFrame {
                codeEditor {
                    text = source + "\n"
                    click()
                    moveCaretToOffset(callOffset)
                }
            }
            awaitCondition("Editing the caller clears its Nextflow diagnostic", 3.minutes) {
                !hasMissingFunctionDiagnostic()
            }
            ideFrame { codeEditor { invokeAction("GotoDeclaration", now = false, component = component) } }
            awaitCondition("Go to Declaration opens the included Nextflow function", 2.minutes) {
                editorText().contains("def label(String name)")
            }
        }
        VmIde.assertNoConsentCrash()
    }
}

@Remote("com.redhat.devtools.lsp4ij.client.indexing.ProjectIndexingManager", plugin = "com.redhat.devtools.lsp4ij")
interface NextflowProjectIndexing {
    fun isIndexingAll(): Boolean
}

@Remote("com.redhat.devtools.lsp4ij.LanguageServerManager", plugin = "com.redhat.devtools.lsp4ij")
interface NextflowLanguageServerManager {
    fun start(serverId: String)
}
