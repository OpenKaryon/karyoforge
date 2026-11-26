package org.openkaryon.karyoforge.languages.packs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class PhpactorIntegrationTest extends NativeLanguageServerTestCase {
    private static final String CONTAINER_LABEL = "org.openkaryon.karyoforge.test=phpactor";

    public void testLinuxPhpactorNavigatesWindowsWorkspaceAndRefreshesDiagnostics() throws Exception {
        Path docker = Path.of(System.getProperty("karyoforge.phpactor.docker")).toAbsolutePath();
        Path phar = Path.of(System.getProperty("karyoforge.phpactor.phar")).toAbsolutePath();
        String image = System.getProperty("karyoforge.phpactor.image");
        assertTrue("Supply the installed Docker CLI", Files.isRegularFile(docker));
        assertTrue("Supply the Phpactor PHAR", Files.isRegularFile(phar));
        assertFalse("Supply a prepared local PHP CLI image", image.isBlank());

        myFixture.addFileToProject("composer.json", """
                {"name":"example/karyoforge-php-test","autoload":{"psr-4":{"Fixture\\\\":"src/"}}}
                """);
        var declaration = myFixture.addFileToProject("src/Helper.php", """
                <?php
                namespace Fixture;
                class Helper {
                    public static function greet(): int { return 42; }
                }
                """).getVirtualFile();
        String source = """
                <?php
                namespace Fixture;
                function main(): int { return Helper::greet(); }
                $incomplete = ;
                """;
        var caller = myFixture.addFileToProject("src/main.php", source).getVirtualFile();
        Path workspace = workspace();
        String container = "karyoforge-php-lsp-" + UUID.randomUUID();
        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = docker.toString();
        profile.serverWorkspaceRoot = "/workspace";
        profile.arguments.addAll(List.of("run", "--interactive", "--rm", "--pull=never", "--network=none",
                "--name", container, "--label", CONTAINER_LABEL,
                "--mount", bind(workspace, "/workspace"), "--mount", bind(phar, "/fixture/phpactor.phar"),
                "--workdir", "/workspace", image, "php", "/fixture/phpactor.phar", "language-server"));

        try {
            verifyServer(LanguagePack.PHP, profile, new Fixture(caller, declaration, "greet", "unexpected", "main",
                    source.replace("$incomplete = ;", "$incomplete = 42;")));
            assertEquals("The Linux PHP server container exits", "", ownedContainer(docker, container));
        } finally {
            if (!ownedContainer(docker, container).isEmpty()) docker(docker, "container", "rm", "-f", container);
        }
    }

    private static String bind(Path source, String destination) {
        return "type=bind,source=" + source + ",target=" + destination + ",readonly";
    }

    private static String ownedContainer(Path docker, String name) throws Exception {
        return docker(docker, "container", "ls", "-a", "--filter", "name=^/" + name + "$",
                "--filter", "label=" + CONTAINER_LABEL, "--format", "{{.ID}}");
    }

    private static String docker(Path docker, String... arguments) throws Exception {
        var command = new ArrayList<String>();
        command.add(docker.toString());
        command.addAll(List.of(arguments));
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        try {
            assertTrue("Docker fixture check timed out", process.waitFor(15, TimeUnit.SECONDS));
            String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(output, 0, process.exitValue());
            return output.strip();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
