package org.openkaryon.karyoforge.languages.packs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class M68kLanguageServerIntegrationTest extends NativeLanguageServerTestCase {
    public void testInstalledServerNavigatesIncludedLabelsAndUpdatesProcessorDiagnostics() throws Exception {
        Path node = Path.of(System.getProperty("karyoforge.m68k.node")).toAbsolutePath();
        Path server = Path.of(System.getProperty("karyoforge.m68k.server")).toAbsolutePath();
        assertTrue("Supply an installed Node executable with -Pm68kNodeExecutable", Files.isRegularFile(node));
        assertTrue("Supply the installed server CLI with -Pm68kServerEntryPoint", Files.isRegularFile(server));
        myFixture.addFileToProject(".m68krc.json", """
                {"processors": ["mc68000"], "vasm": {"provideDiagnostics": false}}
                """);
        var helper = myFixture.addFileToProject("helper.m68k", """
                sample_label:
                    moveq #42,d0
                    rts
                """).getVirtualFile();
        String source = """
                    include "helper.m68k"
                start:
                    bsr sample_label
                    fmove.x fp0,fp1
                """;
        var caller = myFixture.addFileToProject("main.m68k", source).getVirtualFile();

        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = node.toString();
        profile.arguments.addAll(List.of(server.toString(), "--stdio"));
        verifyServer(LanguagePack.M68K, profile, new Fixture(caller, helper, "sample_label",
                "Unsupported on selected processor", "start", source.replace("fmove.x fp0,fp1", "move.l d0,d1")));
    }
}
