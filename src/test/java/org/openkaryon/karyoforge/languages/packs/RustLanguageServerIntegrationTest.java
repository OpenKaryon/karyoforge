package org.openkaryon.karyoforge.languages.packs;

import java.nio.file.Files;
import java.nio.file.Path;

public final class RustLanguageServerIntegrationTest extends NativeLanguageServerTestCase {
    public void testInstalledRustAnalyzerResolvesAFileInAnOfflineCargoProject() throws Exception {
        Path executable = Path.of(System.getProperty("karyoforge.rustAnalyzer.executable"));
        assertTrue("Supply an installed rust-analyzer with -PrustAnalyzerExecutable", Files.isRegularFile(executable));
        Path workspace = workspace();
        myFixture.addFileToProject("Cargo.toml", """
                [package]
                name = "editor-fixture"
                version = "0.1.0"
                edition = "2024"
                """);
        var helper = myFixture.addFileToProject("src/sample.rs", "pub fn sample_value() -> i32 { 42 }\n").getVirtualFile();
        String source = """
                mod sample;

                fn main() {
                    let _ = sample::sample_value();
                    let _amount: i32 = "invalid";
                }
                """;
        var file = myFixture.addFileToProject("src/main.rs", source).getVirtualFile();

        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = executable.toAbsolutePath().toString();
        profile.environment.put("CARGO_NET_OFFLINE", "true");
        profile.environment.put("CARGO_HOME", workspace.resolve("cargo-home").toString());
        profile.environment.put("CARGO_TARGET_DIR", workspace.resolve("cargo-target").toString());
        profile.initializationOptions = """
                {
                    "cachePriming": {"enable": false},
                    "cargo": {"allTargets": false, "buildScripts": {"enable": false}},
                    "checkOnSave": false,
                    "procMacro": {"enable": false}
                }
                """;
        verifyServer(LanguagePack.RUST, profile, new Fixture(file, helper, "sample_value()", "expected i32", "main",
                source.replace("\"invalid\"", "7")));
    }
}
