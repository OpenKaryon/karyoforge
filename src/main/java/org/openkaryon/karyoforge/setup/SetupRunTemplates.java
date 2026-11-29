package org.openkaryon.karyoforge.setup;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Existing root markers and existing tools are both required; templates are never run here. */
public final class SetupRunTemplates {
    private SetupRunTemplates() {}
    public record Template(String name, Path executable, List<String> arguments) {
        public Template { arguments = List.copyOf(arguments); }
        public String commandLine() { return executable.getFileName() + " " + String.join(" ", arguments); }
    }
    public static List<Template> forKind(ProjectKind kind, Path root, SetupTools tools) {
        var result = new ArrayList<Template>();
        switch (kind) {
            case HASKELL -> {
                var locations = tools.serverDirectories("haskell-language-server-wrapper");
                if (Files.isRegularFile(root.resolve("stack.yaml"))) add(result, "Run (stack)", tools.find("stack", locations), List.of("run"));
                if (Files.isRegularFile(root.resolve("cabal.project")) || hasCabal(root)) add(result, "Run (cabal)", tools.find("cabal", locations), List.of("run"));
            }
            case FORTRAN -> { if (Files.isRegularFile(root.resolve("fpm.toml"))) add(result, "Run (fpm)", tools.find("fpm", tools.serverDirectories("fortls")), List.of("run")); }
            case JULIA -> {
                for (String script : List.of("main.jl", "run.jl")) if (Files.isRegularFile(root.resolve(script))) {
                    add(result, "Run " + script, tools.find("julia", tools.serverDirectories("julia")), List.of("--project=.", script)); break;
                }
            }
            default -> { }
        }
        return List.copyOf(result);
    }
    private static void add(List<Template> result, String name, List<Path> executables, List<String> arguments) {
        if (!executables.isEmpty()) result.add(new Template(name, executables.getFirst(), arguments));
    }
    private static boolean hasCabal(Path root) {
        try (var entries = Files.newDirectoryStream(root, "*.cabal")) { for (Path entry : entries) if (Files.isRegularFile(entry)) return true; }
        catch (java.io.IOException | java.nio.file.DirectoryIteratorException unavailable) { }
        return false;
    }
}
