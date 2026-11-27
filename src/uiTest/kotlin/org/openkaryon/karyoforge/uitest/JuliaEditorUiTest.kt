package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Test
import java.awt.event.KeyEvent
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class JuliaEditorUiTest {
    @Test
    fun juliaEditorRequestsTheLanguageServerOutlineAndCommentsTheModule() {
        val fixture = VmIde.fixtures.resolve("julia")
        val executable = fixture.resolve("runtime/bin/julia.exe")
        val serverProject = fixture.resolve("server-project")
        require(Files.isRegularFile(executable) && Files.isRegularFile(serverProject.resolve("Project.toml"))) {
            "Build the Julia GUI fixtures with the installed Julia runtime and LanguageServer environment"
        }
        val project = VmIde.project("julia editor")
        val source = project.resolve("analysis.jl")
        source.writeText("module Analysis\nexport area\narea(r) = pi * r^2\nend\n")
        val depot = VmIde.root.resolve("julia-depot").createDirectories()
        val log = VmIde.root.resolve("results/julia-server.log")
        val depotPath = listOf(depot, fixture.resolve("depot")).joinToString(File.pathSeparator)
        val wireLog = VmIde.root.resolve("results/julia-protocol.log")
        val launch = VmIde.root.resolve("launch-julia-server.jl")
        launch.writeText("""
            using Logging

            struct ProtocolTrace <: IO
                output::IO
                log::IO
            end

            Base.isopen(trace::ProtocolTrace) = isopen(trace.output)
            function Base.flush(trace::ProtocolTrace)
                flush(trace.output)
                flush(trace.log)
            end
            function Base.unsafe_write(trace::ProtocolTrace, data::Ptr{UInt8}, size::UInt)
                count = Base.unsafe_write(trace.output, data, size)
                Base.unsafe_write(trace.log, data, size)
                return count
            end

            using LanguageServer
            function run_server()
                open(ENV["KARYOFORGE_JULIA_WIRE_LOG"], "w") do wire
                    runserver(stdin, ProtocolTrace(stdout, wire))
                end
            end

            open(ENV["KARYOFORGE_JULIA_TEST_LOG"], "w") do test_log
                flush_timer = Timer(_ -> flush(test_log), 0.0; interval=1.0)
                global_logger(ConsoleLogger(test_log, Logging.Debug))
                try
                    run_server()
                finally
                    close(flush_timer)
                end
            end
        """.trimIndent())
        val context = VmIde.context("julia-editor", project)
        context.pluginConfigurator.installPluginFromDir(
            Path.of(System.getProperty("karyoforge.ui.testPlugins")).resolve("lsp4ij"))
        context.paths.configDir.resolve("options/karyoforge-language-packs.xml").writeText("""
            <application>
              <component name="KaryoForgeLanguagePacks">
                <option name="entries"><map>
                  <entry key="julia"><value><Profile>
                    <option name="enabled" value="true"/>
                    <option name="executable" value="${xml(executable.toString())}"/>
                    <option name="arguments"><list>
                      <option value="--startup-file=no"/><option value="--history-file=no"/>
                      <option value="--project=${xml(serverProject.toString())}"/>
                      <option value="--compiled-modules=existing"/><option value="-O0"/>
                      <option value="${xml(launch.toString())}"/>
                    </list></option>
                    <option name="environment"><map>
                      <entry key="JULIA_DEPOT_PATH" value="${xml(depotPath)}"/>
                      <entry key="JULIA_LOAD_PATH" value="@;@stdlib"/>
                      <entry key="JULIA_PKG_OFFLINE" value="true"/>
                      <entry key="JULIA_PKG_PRECOMPILE_AUTO" value="0"/>
                      <entry key="JULIA_NUM_THREADS" value="2"/>
                      <entry key="KARYOFORGE_JULIA_TEST_LOG" value="${xml(log.toString())}"/>
                      <entry key="KARYOFORGE_JULIA_WIRE_LOG" value="${xml(wireLog.toString())}"/>
                    </map></option>
                  </Profile></value></entry>
                </map></option>
              </component>
            </application>
        """.trimIndent())

        context.runIdeWithDriver(runTimeout = 24.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            openOwnedFile(source)
            awaitCondition("Julia LanguageServer handles the initialized notification", 13.minutes) {
                Files.isRegularFile(log) && Files.readString(log).contains("initialized_notification")
            }
            ideFrame {
                codeEditor {
                    click()
                    invokeAction("FileStructurePopup", now = false, component = component)
                }
            }
            val areaName = Regex(""""name"\s*:\s*"area"""")
            awaitCondition("File Structure receives the Julia module function", 5.minutes) {
                Files.isRegularFile(wireLog) && Files.readAllLines(wireLog).any {
                    it.contains("\"result\"") && it.contains("\"selectionRange\"") && areaName.containsMatchIn(it)
                }
            }
            ideFrame {
                codeEditor {
                    keyboard { hotKey(KeyEvent.VK_ESCAPE) }
                    click()
                    moveCaretToOffset(0)
                    invokeAction("CommentByLineComment", now = false, component = component)
                }
            }
            awaitCondition("The Julia editor prefixes the module with a comment") {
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
