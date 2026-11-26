package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.Document
import com.intellij.driver.sdk.getHighlights
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class CSharpEditorUiTest {
    @Test
    fun ordinaryEditorPullsFreshDiagnosticsAndNavigatesToADeclaration() {
        val fixture = VmIde.fixtures.resolve("csharp")
        val sdk = fixture.resolve("dotnet")
        val dotnet = sdk.resolve("dotnet.exe")
        val server = fixture.resolve("server/CSharpLanguageServer.dll")
        require(Files.isRegularFile(dotnet) && Files.isRegularFile(server)) {
            "Build the C# GUI fixture with the test SDK and csharp-ls installation directories"
        }
        val project = VmIde.project("csharp editor")
        val caller = project.resolve("Program.cs")
        val firstMissing = "MissingFirstFixture"
        val secondMissing = "MissingSecondFixture"
        val initial = """
            public static class Program
            {
                public static void Main()
                {
                    System.Console.WriteLine(Samples.SampleValue());
                    $firstMissing();
                }
            }
        """.trimIndent() + "\n"
        val changed = initial.replace(firstMissing, secondMissing)
        val fixed = changed.replace("$secondMissing();", "System.Console.WriteLine(7);")
        caller.writeText(initial)
        project.resolve("Samples.cs").writeText("public static class Samples { public static int SampleValue() => 42; }\n")
        project.resolve("Fixture.csproj").writeText("""
            <Project Sdk="Microsoft.NET.Sdk">
                <PropertyGroup>
                    <OutputType>Exe</OutputType>
                    <TargetFramework>net10.0</TargetFramework>
                    <NuGetAudit>false</NuGetAudit>
                </PropertyGroup>
            </Project>
        """.trimIndent())
        project.resolve("NuGet.Config").writeText("<configuration><packageSources><clear /></packageSources></configuration>")

        val caches = Files.createTempDirectory(VmIde.root, "dotnet-caches-")
        val environment = mapOf(
            "PATH" to "$sdk;${System.getenv("PATH").orEmpty()}",
            "DOTNET_ROOT" to sdk.toString(),
            "DOTNET_ROOT_X64" to sdk.toString(),
            "DOTNET_CLI_HOME" to caches.resolve("cli-home").toString(),
            "DOTNET_CLI_TELEMETRY_OPTOUT" to "1",
            "DOTNET_GENERATE_ASPNET_CERTIFICATE" to "false",
            "DOTNET_CLI_WORKLOAD_UPDATE_NOTIFY_DISABLE" to "true",
            "NUGET_PACKAGES" to caches.resolve("packages").toString(),
            "NUGET_HTTP_CACHE_PATH" to caches.resolve("http-cache").toString()
        )
        restore(dotnet, project, environment)

        val context = VmIde.context("csharp-editor", project)
        context.pluginConfigurator.installPluginFromDir(
            Path.of(System.getProperty("karyoforge.ui.testPlugins")).resolve("lsp4ij"))
        val variables = environment.entries.joinToString("\n") { (name, value) ->
            """<entry key="$name" value="${xmlAttribute(value)}"/>"""
        }
        context.paths.configDir.resolve("options/karyoforge-language-packs.xml").writeText("""
            <application>
              <component name="KaryoForgeLanguagePacks">
                <option name="entries">
                  <map>
                    <entry key="csharp">
                      <value>
                        <Profile>
                          <option name="enabled" value="true"/>
                          <option name="executable" value="${xmlAttribute(dotnet.toString())}"/>
                          <option name="arguments"><list><option value="${xmlAttribute(server.toString())}"/></list></option>
                          <option name="environment"><map>$variables</map></option>
                        </Profile>
                      </value>
                    </entry>
                  </map>
                </option>
              </component>
            </application>
        """.trimIndent())

        context.runIdeWithDriver(runTimeout = 18.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            openOwnedFile(caller)
            lateinit var document: Document
            ideFrame { document = codeEditor().document }
            fun reports(name: String) = getHighlights(document).any { it.getDescription()?.contains(name) == true }
            awaitCondition("The C# editor receives the first compiler diagnostic", 6.minutes) { reports(firstMissing) }

            ideFrame {
                codeEditor {
                    click()
                    moveCaretToOffset(initial.indexOf("SampleValue()") + 2)
                    invokeAction("GotoDeclaration", now = false, component = component)
                }
            }
            awaitCondition("Go to Declaration opens the sibling C# type", 2.minutes) {
                var text = ""
                ideFrame { text = codeEditor().text }
                text.contains("public static class Samples")
            }

            openOwnedFile(caller)
            ideFrame { document = codeEditor().document }
            editAndSave(caller, changed)
            awaitCondition("The edited caller receives a fresh diagnostic", 3.minutes) {
                reports(secondMissing) && !reports(firstMissing)
            }
            editAndSave(caller, fixed)
            awaitCondition("The fixed caller clears the second diagnostic", 3.minutes) { !reports(secondMissing) }
        }
        VmIde.assertNoConsentCrash()
    }

    private fun Driver.editAndSave(path: Path, text: String) {
        ideFrame {
            codeEditor {
                this.text = text
                invokeAction("SaveAll", now = false, component = component)
            }
        }
        awaitCondition("The editor saves the current C# source", 1.minutes) {
            path.readText().replace("\r\n", "\n") == text
        }
    }

    private fun restore(dotnet: Path, project: Path, environment: Map<String, String>) {
        val log = VmIde.root.resolve("results/csharp-restore.log")
        val command = ProcessBuilder(dotnet.toString(), "restore", "Fixture.csproj", "--configfile", "NuGet.Config")
            .directory(project.toFile()).redirectErrorStream(true).redirectOutput(log.toFile())
        command.environment().putAll(environment)
        val process = command.start()
        try {
            check(process.waitFor(150, TimeUnit.SECONDS)) { "The isolated .NET restore timed out" }
            check(process.exitValue() == 0) { log.readText() }
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private fun xmlAttribute(value: String): String =
        value.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
}
