package org.openkaryon.karyoforge.setup;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Existing tool locations only. Discovery does not execute an executable or install software. */
public final class SetupTools {
    private final Map<String, String> environment;
    private final Path home;
    private final boolean windows;
    private final List<Path> directories;
    public SetupTools(Map<String, String> environment, Path home, boolean windows) {
        this.environment = Map.copyOf(environment); this.home = home; this.windows = windows;
        var paths = new ArrayList<Path>(); String raw = value("PATH");
        if (raw != null) for (String part : raw.split(windows ? ";" : File.pathSeparator)) {
            String path = part.strip();
            if (path.length() >= 2 && path.startsWith("\"") && path.endsWith("\"")) path = path.substring(1, path.length() - 1);
            if (path.isBlank()) continue;
            try { paths.add(Path.of(path)); } catch (RuntimeException invalid) { }
        }
        directories = List.copyOf(paths);
    }
    public static SetupTools system() {
        return new SetupTools(System.getenv(), Path.of(System.getProperty("user.home")), System.getProperty("os.name").startsWith("Windows"));
    }
    public boolean windows() { return windows; }
    public Path home() { return home; }
    public String value(String key) {
        String result = environment.get(key); if (result != null || !windows) return result;
        return environment.entrySet().stream().filter(entry -> entry.getKey().equalsIgnoreCase(key)).map(Map.Entry::getValue).findFirst().orElse(null);
    }
    public List<Path> find(String name, List<Path> extra) {
        var paths = new LinkedHashSet<Path>(); var search = new ArrayList<>(directories); search.addAll(extra);
        for (Path directory : search) {
            if (directory == null || storeAlias(directory)) continue;
            Path file = directory.resolve(name + (windows ? ".exe" : ""));
            if (Files.isRegularFile(file)) paths.add(file.toAbsolutePath().normalize());
        }
        return List.copyOf(paths);
    }
    public static boolean storeAlias(Path directory) {
        String path = directory.toString().replace('/', '\\').toLowerCase(Locale.ROOT);
        return path.endsWith("\\microsoft\\windowsapps") || path.contains("\\microsoft\\windowsapps\\");
    }
    public List<Path> serverDirectories(String server) {
        var paths = new ArrayList<Path>();
        switch (server) {
            case "gopls" -> {
                String go = value("GOPATH");
                if (go != null) for (String part : go.split(windows ? ";" : File.pathSeparator)) if (!part.isBlank()) paths.add(Path.of(part.strip(), "bin"));
                paths.add(home.resolve("go/bin"));
            }
            case "rust-analyzer", "sprocket" -> paths.add(Path.of(or("CARGO_HOME", home.resolve(".cargo").toString()), "bin"));
            case "clangd" -> {
                if (windows) paths.add(Path.of(or("ProgramFiles", "C:/Program Files"), "LLVM/bin"));
                else { paths.add(Path.of("/usr/bin")); paths.add(Path.of("/opt/homebrew/opt/llvm/bin")); }
            }
            case "csharp-ls" -> paths.add(home.resolve(".dotnet/tools"));
            case "haskell-language-server-wrapper" -> {
                String prefix = value("GHCUP_INSTALL_BASE_PREFIX"); if (prefix != null && !prefix.isBlank()) paths.add(Path.of(prefix, "ghcup/bin"));
                paths.add(home.resolve(".ghcup/bin")); if (windows) paths.add(Path.of("C:/ghcup/bin"));
            }
            case "julia" -> {
                paths.add(home.resolve(".juliaup/bin"));
                if (windows) paths.addAll(versioned(Path.of(or("LOCALAPPDATA", home.resolve("AppData/Local").toString()), "Programs"), "Julia-", "bin"));
            }
            case "fortls", "benten-ls" -> {
                paths.add(home.resolve(".local/bin"));
                if (windows) paths.addAll(versioned(Path.of(or("APPDATA", home.resolve("AppData/Roaming").toString()), "Python"), "Python", "Scripts"));
            }
            default -> { }
        }
        return List.copyOf(paths);
    }
    public List<Path> javaRuntimes() {
        var paths = new LinkedHashSet<Path>(); String javaHome = value("JAVA_HOME");
        if (javaHome != null && !javaHome.isBlank()) addJava(paths, Path.of(javaHome));
        paths.addAll(find("java", List.of())); addJava(paths, Path.of(System.getProperty("java.home")));
        return List.copyOf(paths);
    }
    private void addJava(Set<Path> found, Path root) {
        Path path = root.resolve(windows ? "bin/java.exe" : "bin/java"); if (Files.isRegularFile(path)) found.add(path.toAbsolutePath().normalize());
    }
    String or(String key, String fallback) { String result = value(key); return result == null || result.isBlank() ? fallback : result; }
    static List<Path> versioned(Path parent, String prefix, String child) {
        var found = new ArrayList<Path>();
        if (Files.isDirectory(parent)) try (var entries = Files.newDirectoryStream(parent, prefix + "*")) {
            for (Path entry : entries) if (Files.isDirectory(entry.resolve(child))) found.add(entry.resolve(child));
        } catch (java.io.IOException | java.nio.file.DirectoryIteratorException unavailable) { }
        found.sort(Comparator.reverseOrder()); return found;
    }
}
