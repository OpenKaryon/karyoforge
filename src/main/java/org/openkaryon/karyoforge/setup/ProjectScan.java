package org.openkaryon.karyoforge.setup;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.*;

/** Cancellable breadth-first evidence scan. Does not read file contents or open IDE documents. */
public final class ProjectScan {
    public static final Bounds DEFAULT_BOUNDS = new Bounds(6, 4_000, Duration.ofSeconds(10));
    private static final Set<String> EXCLUDED = Set.of(".git", ".idea", ".gradle", ".intellijplatform", ".openkaryon",
            ".venv", ".env", "venv", "env", "envs", "node_modules", "target", "build", "out", "dist", "work", "generated",
            "__pycache__", ".mypy_cache", ".pytest_cache", ".next", "coverage");
    private ProjectScan() {}
    public record Bounds(int depth, int entries, Duration duration) {
        public Bounds {
            if (depth < 0 || depth > 64 || entries < 1 || entries > 100_000 || duration == null || duration.isNegative() || duration.isZero())
                throw new IllegalArgumentException("Choose positive bounded project scan limits.");
            duration.toNanos();
        }
    }
    public record Match(int files, List<String> examples) {
        public Match { examples = List.copyOf(examples); }
    }
    public record Result(Path root, Map<ProjectKind, Match> matches, int visitedEntries, int skippedDirectories,
                         boolean entryLimited, boolean depthLimited, boolean timeLimited) {
        public Result { matches = Collections.unmodifiableMap(new LinkedHashMap<>(matches)); }
        public boolean limited() { return entryLimited || depthLimited || timeLimited; }
    }
    private record Directory(Path path, int depth) {}

    public static Result read(Path root, Bounds bounds, Runnable check) throws IOException {
        check.run(); Path realRoot = root.toRealPath();
        if (!Files.isDirectory(realRoot)) throw new IOException("Choose an existing project directory.");
        long started = System.nanoTime(); var queue = new ArrayDeque<Directory>(); queue.add(new Directory(realRoot, 0));
        var visited = new HashSet<Path>(); var counts = new EnumMap<ProjectKind, Integer>(ProjectKind.class);
        var examples = new EnumMap<ProjectKind, List<String>>(ProjectKind.class);
        int entries = 0, skipped = 0; boolean entryLimited = false, depthLimited = false, timeLimited = false;
        scan: while (!queue.isEmpty()) {
            check.run(); if (System.nanoTime() - started >= bounds.duration().toNanos()) { timeLimited = true; break; }
            Directory directory = queue.removeFirst(); Path real;
            try { real = directory.path().toRealPath(); } catch (IOException missing) { skipped++; continue; }
            if (!real.startsWith(realRoot) || !visited.add(real)) { skipped++; continue; }
            try (var children = Files.newDirectoryStream(directory.path())) {
                for (Path child : children) {
                    check.run();
                    if (entries >= bounds.entries()) { entryLimited = true; break scan; }
                    if (System.nanoTime() - started >= bounds.duration().toNanos()) { timeLimited = true; break scan; }
                    entries++; BasicFileAttributes attributes;
                    try { attributes = Files.readAttributes(child, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS); }
                    catch (IOException missing) { continue; }
                    String name = child.getFileName().toString();
                    if (attributes.isSymbolicLink()) continue;
                    if (attributes.isDirectory()) {
                        if (EXCLUDED.contains(name.toLowerCase(Locale.ROOT))) { skipped++; continue; }
                        if (directory.depth() >= bounds.depth()) { depthLimited = true; skipped++; continue; }
                        queue.addLast(new Directory(child, directory.depth() + 1));
                    } else if (attributes.isRegularFile()) {
                        for (ProjectKind kind : ProjectKind.values()) if (kind.accepts(name)) {
                            counts.merge(kind, 1, Integer::sum);
                            var names = examples.computeIfAbsent(kind, ignored -> new ArrayList<>());
                            if (names.size() < 3) names.add(realRoot.relativize(child).toString());
                        }
                    }
                }
            } catch (IOException | DirectoryIteratorException unreadable) { skipped++; }
        }
        var matches = new LinkedHashMap<ProjectKind, Match>();
        for (ProjectKind kind : ProjectKind.values()) if (counts.containsKey(kind)) matches.put(kind, new Match(counts.get(kind), examples.get(kind)));
        return new Result(realRoot, matches, entries, skipped, entryLimited, depthLimited, timeLimited);
    }
}
