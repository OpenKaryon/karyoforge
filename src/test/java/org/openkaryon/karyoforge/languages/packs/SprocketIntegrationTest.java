package org.openkaryon.karyoforge.languages.packs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class SprocketIntegrationTest extends NativeLanguageServerTestCase {
    public void testSprocketNavigatesImportedTasksAndUpdatesPulledDiagnostics() throws Exception {
        Path server = Path.of(System.getProperty("karyoforge.sprocket.executable")).toAbsolutePath();
        assertTrue("Supply an installed Sprocket with -PsprocketExecutable", Files.isRegularFile(server));
        var task = myFixture.addFileToProject("provider.wdl", """
                version 1.1

                task compose {
                    command <<<
                        echo "hello"
                    >>>
                    output {
                        String message = read_string(stdout())
                    }
                }
                """).getVirtualFile();
        String source = """
                version 1.1

                import "provider.wdl" as provider

                workflow sample_workflow {
                    call provider.compose
                    output {
                        String greeting = missing_name
                    }
                }
                """;
        var caller = myFixture.addFileToProject("workflow.wdl", source).getVirtualFile();
        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = server.toString();
        profile.arguments.addAll(List.of("analyzer", "--stdio"));
        verifyServer(LanguagePack.WDL, profile, new Fixture(caller, task, "compose", "missing_name",
                "sample_workflow", source.replace("missing_name", "compose.message")), task);
    }
}
