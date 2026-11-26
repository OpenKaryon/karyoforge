package org.openkaryon.karyoforge.languages.packs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class CSharpLanguageServerIntegrationTest extends NativeLanguageServerTestCase {
    public void testInstalledServerNavigatesAndRefreshesCompilerDiagnostics() throws Exception {
        Path server = Path.of(System.getProperty("karyoforge.csharpLs.executable")).toAbsolutePath();
        assertTrue("Supply an installed C# server with -PcsharpLsExecutable", Files.isRegularFile(server));
        Path workspace = workspace();
        myFixture.addFileToProject("Fixture.csproj", """
                <Project Sdk="Microsoft.NET.Sdk">
                  <PropertyGroup>
                    <OutputType>Exe</OutputType>
                    <TargetFramework>net10.0</TargetFramework>
                    <NuGetAudit>false</NuGetAudit>
                  </PropertyGroup>
                </Project>
                """);
        myFixture.addFileToProject("NuGet.Config", """
                <configuration>
                  <packageSources><clear /></packageSources>
                </configuration>
                """);
        var helper = myFixture.addFileToProject("Samples.cs", """
                public static class Samples
                {
                    public static int SampleValue() => 42;
                }
                """).getVirtualFile();
        String source = """
                public static class Program
                {
                    public static void Main()
                    {
                        System.Console.WriteLine(Samples.SampleValue());
                        MissingCsharpFixture();
                    }
                }
                """;
        var caller = myFixture.addFileToProject("Program.cs", source).getVirtualFile();

        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = server.toString();
        profile.environment.putAll(Map.of(
                "DOTNET_CLI_HOME", workspace.resolve("cli-home").toString(),
                "DOTNET_CLI_TELEMETRY_OPTOUT", "1",
                "DOTNET_GENERATE_ASPNET_CERTIFICATE", "false",
                "DOTNET_CLI_WORKLOAD_UPDATE_NOTIFY_DISABLE", "true",
                "NUGET_PACKAGES", workspace.resolve("packages").toString(),
                "NUGET_HTTP_CACHE_PATH", workspace.resolve("http-cache").toString()));
        restoreProject(workspace, profile.environment);

        verifyServer(LanguagePack.CSHARP, profile, new Fixture(caller, helper, "SampleValue()",
                "MissingCsharpFixture", "Main()",
                source.replace("MissingCsharpFixture();", "System.Console.WriteLine(7);")));
    }

    private static void restoreProject(Path workspace, Map<String, String> environment) throws Exception {
        Path log = workspace.resolve("restore.log");
        var command = new ProcessBuilder(System.getProperty("karyoforge.dotnet.executable"), "restore", "Fixture.csproj",
                "--configfile", "NuGet.Config")
                .directory(workspace.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile());
        command.environment().putAll(environment);
        var process = command.start();
        try {
            assertTrue("The dependency-free C# project must restore with the installed SDK", process.waitFor(45, TimeUnit.SECONDS));
            assertEquals(Files.readString(log), 0, process.exitValue());
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
