package org.openkaryon.karyoforge.setup;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import static org.junit.Assert.*;

public final class SetupToolsTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    @Test public void windowsPathDiscoveryHandlesQuotingCaseDuplicatesAndStoreAliasesWithoutExecutingFiles() throws Exception {
        Path root = temporary.newFolder("tool discovery").toPath(); Path bin = Files.createDirectory(root.resolve("bin")); Path store = Files.createDirectories(root.resolve("AppData/Local/Microsoft/WindowsApps")); Path go = Files.createDirectories(root.resolve("home/go/bin"));
        Files.writeString(bin.resolve("python.exe"), "not an executable"); Files.writeString(store.resolve("python.exe"), "Store alias"); Files.writeString(go.resolve("gopls.exe"), "not an executable");
        var tools = new SetupTools(Map.of("Path", store + ";\"" + bin + "\";" + bin), root.resolve("home"), true);
        assertEquals(List.of(bin.resolve("python.exe").toAbsolutePath().normalize()), tools.find("python", List.of()));
        assertTrue(tools.find("gopls", List.of()).isEmpty()); assertEquals(List.of(go.resolve("gopls.exe")), tools.find("gopls", tools.serverDirectories("gopls")));
        assertTrue(SetupTools.storeAlias(store)); assertEquals(tools.value("Path"), tools.value("PATH"));
    }
    @Test public void rootRunMarkersAndInstalledToolsAreBothRequiredAndOnlyDocumentedTemplatesAreSuggested() throws Exception {
        Path root = temporary.newFolder("run recommendations").toPath(); Path home = Files.createDirectory(root.resolve("home"));
        Path ghcup = Files.createDirectories(root.resolve("ghcup/ghcup/bin")); Path local = Files.createDirectories(home.resolve(".local/bin")); Path julia = Files.createDirectories(home.resolve(".juliaup/bin")); Path project = Files.createDirectory(root.resolve("project"));
        var tools = new SetupTools(Map.of("GHCUP_INSTALL_BASE_PREFIX", root.resolve("ghcup").toString()), home, true);
        assertTrue(SetupRunTemplates.forKind(ProjectKind.HASKELL, project, tools).isEmpty());
        for (String name : List.of("stack.yaml", "demo.cabal", "fpm.toml", "main.jl", "run.jl")) Files.writeString(project.resolve(name), "");
        assertTrue(SetupRunTemplates.forKind(ProjectKind.HASKELL, project, tools).isEmpty());
        for (String name : List.of("stack.exe", "cabal.exe")) Files.writeString(ghcup.resolve(name), "");
        Files.writeString(local.resolve("fpm.exe"), ""); Files.writeString(julia.resolve("julia.exe"), "");
        assertEquals(List.of("Run (stack)", "Run (cabal)"), SetupRunTemplates.forKind(ProjectKind.HASKELL, project, tools).stream().map(SetupRunTemplates.Template::name).toList());
        assertEquals("fpm.exe run", SetupRunTemplates.forKind(ProjectKind.FORTRAN, project, tools).getFirst().commandLine());
        assertEquals(List.of("--project=.", "main.jl"), SetupRunTemplates.forKind(ProjectKind.JULIA, project, tools).getFirst().arguments());
        assertTrue(SetupRunTemplates.forKind(ProjectKind.GO, project, tools).isEmpty());
    }
}
