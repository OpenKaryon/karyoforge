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

class FortranEditorUiTest {
    @Test
    fun freeFormCallerNavigatesToFixedFormDeclarationAndUpdatesDiagnostics() {
        val libraries = VmIde.fixtures.resolve("fortls")
        require(Files.isRegularFile(libraries.resolve("fortls/__main__.py"))) {
            "Build the GUI bundle with -PfortlsGuiSitePackages and the installed fortls packages"
        }
        val project = VmIde.project("fortran editor")
        val caller = project.resolve("main.f90")
        val source = """
            program sample
              use geometry
              use missing_fixture
              implicit none
              print *, area(2.0)
            end program sample
        """.trimIndent() + "\n"
        val repaired = source.replace("  use missing_fixture\n", "")
        caller.writeText(source)
        project.resolve("geometry.F").writeText(
            "      MODULE geometry\n" +
                "      CONTAINS\n" +
                "      REAL FUNCTION area(side)\n" +
                "      REAL, INTENT(IN) :: side\n" +
                "      area = side * side\n" +
                "      END FUNCTION area\n" +
                "      END MODULE geometry\n"
        )

        val context = VmIde.context("fortran-editor", project)
        context.pluginConfigurator.installPluginFromDir(
            Path.of(System.getProperty("karyoforge.ui.testPlugins")).resolve("lsp4ij"))
        context.paths.configDir.resolve("options/karyoforge-language-packs.xml").writeText("""
            <application>
              <component name="KaryoForgeLanguagePacks">
                <option name="entries"><map>
                  <entry key="fortran"><value><Profile>
                    <option name="enabled" value="true"/>
                    <option name="executable" value="%PYTHON%"/>
                    <option name="arguments"><list>
                      <option value="-B"/><option value="-S"/><option value="-m"/><option value="fortls"/>
                      <option value="--disable_autoupdate"/><option value="--nthreads"/><option value="1"/>
                    </list></option>
                    <option name="environment"><map><entry key="PYTHONPATH" value="%LIBRARIES%"/></map></option>
                  </Profile></value></entry>
                </map></option>
              </component>
            </application>
        """.trimIndent().replace("%PYTHON%", xmlAttribute(VmIde.python.toString()))
            .replace("%LIBRARIES%", xmlAttribute(libraries.toString())))

        context.runIdeWithDriver(runTimeout = 15.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            openOwnedFile(caller)
            lateinit var document: Document
            ideFrame { document = codeEditor().document }
            fun reportsMissingModule() = getHighlights(document).any {
                it.getDescription()?.contains("missing_fixture") == true
            }
            awaitCondition("fortls reports the missing module", 4.minutes) { reportsMissingModule() }
            ideFrame {
                codeEditor {
                    click()
                    moveCaretToOffset(source.indexOf("area(") + 2)
                    invokeAction("GotoDeclaration", now = false, component = component)
                }
            }
            awaitCondition("Go to Declaration opens the fixed-form file", 2.minutes) {
                var current = ""
                ideFrame { current = codeEditor().text }
                current.contains("      REAL FUNCTION area(side)")
            }

            openOwnedFile(caller)
            ideFrame { document = codeEditor().document }
            awaitCondition("The original diagnostic is visible after reopening", 2.minutes) { reportsMissingModule() }
            ideFrame {
                codeEditor {
                    text = repaired
                    invokeAction("SaveAll", now = false, component = component)
                }
            }
            awaitCondition("The repaired free-form source is saved") {
                Files.readString(caller).replace("\r\n", "\n") == repaired
            }
            awaitCondition("fortls clears the missing-module diagnostic", 3.minutes) { !reportsMissingModule() }
            ideFrame {
                codeEditor {
                    click()
                    moveCaretToOffset(0)
                    invokeAction("CommentByLineComment", now = false, component = component)
                }
            }
            awaitCondition("The Fortran editor prefixes the program line with a comment") {
                document.getText().lineSequence().first().startsWith("!")
            }
        }
        VmIde.assertNoConsentCrash()
    }

    private fun xmlAttribute(value: String): String =
        value.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
}
