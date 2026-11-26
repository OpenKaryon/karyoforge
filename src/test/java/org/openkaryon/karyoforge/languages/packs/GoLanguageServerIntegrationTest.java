package org.openkaryon.karyoforge.languages.packs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

public final class GoLanguageServerIntegrationTest extends NativeLanguageServerTestCase {
    public void testInstalledGoplsServesNativeDefinitionsSymbolsAndDiagnostics() throws Exception {
        Path executable = Path.of(System.getProperty("karyoforge.gopls.executable"));
        assertTrue("Supply an installed gopls with -PgoplsExecutable", Files.isRegularFile(executable));
        Path caches = Files.createDirectories(workspace().resolve("tool-caches"));
        myFixture.addFileToProject("go.mod", "module example.com/karyoforge/editor\n\ngo 1.26.0\n");
        var helper = myFixture.addFileToProject("helper.go", "package main\n\nfunc sample() int { return 42 }\n").getVirtualFile();
        String unknown = "missingGoFunction";
        String source = "package main\n\nfunc main() {\n\tprintln(sample())\n\t" + unknown + "()\n}\n";
        var file = myFixture.addFileToProject("main.go", source).getVirtualFile();

        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = executable.toAbsolutePath().toString();
        profile.arguments.add("serve");
        profile.environment.putAll(Map.ofEntries(
                Map.entry("GOTOOLCHAIN", "local"),
                Map.entry("GOPROXY", "off"),
                Map.entry("GOSUMDB", "off"),
                Map.entry("GOWORK", "off"),
                Map.entry("GOENV", "off"),
                Map.entry("GOFLAGS", "-mod=readonly"),
                Map.entry("GOPACKAGESDRIVER", "off"),
                Map.entry("GOTELEMETRY", "off"),
                Map.entry("GOCACHE", caches.resolve("build").toString()),
                Map.entry("GOMODCACHE", caches.resolve("modules").toString()),
                Map.entry("GOPATH", caches.resolve("gopath").toString()),
                Map.entry("GOPLSCACHE", caches.resolve("gopls").toString())));
        profile.serverSettings = "{\"gopls\":{\"staticcheck\":false}}";
        verifyServer(LanguagePack.GO, profile, new Fixture(file, helper, "sample()", unknown, "main",
                source.replace(unknown + "()", "println(7)")));
    }
}
