package org.openkaryon.karyoforge.languages.packs;

import java.nio.file.Files;
import java.nio.file.Path;

public final class MakefileLanguageServerIntegrationTest extends NativeLanguageServerTestCase {
    public void testMakeLsFindsAnIncludedTargetAndUpdatesDiagnosticsWithoutRunningRecipes() throws Exception {
        Path server = Path.of(System.getProperty("karyoforge.makeLs.executable")).toAbsolutePath();
        assertTrue("Supply an installed make-ls with -PmakeLsExecutable", Files.isRegularFile(server));
        var included = myFixture.addFileToProject("defaults.mk", """
                VALUE := 42
                .PHONY: example_target
                example_target:
                \t@echo example
                """).getVirtualFile();
        String source = """
                include defaults.mk
                .PHONY: all
                all: example_target missing_make_fixture
                \t@echo $(VALUE)
                """;
        var caller = myFixture.addFileToProject("Makefile", source).getVirtualFile();

        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = server.toString();
        verifyServer(LanguagePack.MAKEFILE, profile, new Fixture(caller, included, "example_target",
                "missing_make_fixture", "all", source.replace(" missing_make_fixture", "")));
    }
}
