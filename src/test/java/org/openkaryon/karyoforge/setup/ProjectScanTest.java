package org.openkaryon.karyoforge.setup;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public final class ProjectScanTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private Path root() throws Exception { return temporary.newFolder("scan project").toPath(); }
    @Test public void allSeventeenKindsComeFromNamesWithoutReadingTheirInvalidUtf8Contents() throws Exception {
        Path root = root();
        for (String name : List.of("pyproject.toml", "go.mod", "Cargo.toml", "CMakeLists.txt", "DESCRIPTION", "main.nf", "nextflow.config", "analysis.ipynb", "Makefile", "App.csproj", "composer.json", "boot.m68k", "Snakefile", "align.wdl", "tool.cwl", "fpm.toml", "stack.yaml", "Project.toml")) Files.write(root.resolve(name), new byte[]{(byte) 255, 0});
        Files.createDirectories(root.resolve(".venv/lib")); Files.writeString(root.resolve(".venv/lib/hidden.R"), "");
        var scan = ProjectScan.read(root, ProjectScan.DEFAULT_BOUNDS, () -> {});
        assertEquals(List.of(ProjectKind.values()), List.copyOf(scan.matches().keySet()));
        assertEquals(1, scan.matches().get(ProjectKind.R).files()); assertEquals(2, scan.matches().get(ProjectKind.NEXTFLOW).files());
        assertFalse(scan.limited()); assertEquals(1, scan.skippedDirectories());
    }
    @Test public void entryDepthAndTimeLimitsReportPartialEvidenceRatherThanSuccessForTheWholeTree() throws Exception {
        Path root = root(); Files.createDirectories(root.resolve("nested/deeper")); Files.writeString(root.resolve("nested/deeper/main.py"), "");
        for (int i = 0; i < 20; i++) Files.writeString(root.resolve("source" + i + ".go"), "");
        var entry = ProjectScan.read(root, new ProjectScan.Bounds(6, 3, Duration.ofSeconds(10)), () -> {});
        assertEquals(3, entry.visitedEntries()); assertTrue(entry.entryLimited());
        var depth = ProjectScan.read(root, new ProjectScan.Bounds(0, 4000, Duration.ofSeconds(10)), () -> {});
        assertTrue(depth.depthLimited()); assertFalse(depth.matches().containsKey(ProjectKind.PYTHON));
        var timed = ProjectScan.read(root, new ProjectScan.Bounds(6, 4000, Duration.ofNanos(1)), () -> {});
        assertTrue(timed.timeLimited()); assertTrue(timed.limited());
    }
    @Test public void cancellationIsNotSwallowedAsAnUnreadableDirectory() throws Exception {
        Path root = root(); Files.writeString(root.resolve("main.py"), ""); var checks = new AtomicInteger();
        try { ProjectScan.read(root, ProjectScan.DEFAULT_BOUNDS, () -> { if (checks.incrementAndGet() == 3) throw new CancellationException("owned scan stopped"); }); fail(); }
        catch (CancellationException expected) { assertEquals("owned scan stopped", expected.getMessage()); }
        assertEquals("", Files.readString(root.resolve("main.py")));
    }
    @Test public void samplesAreBoundedAndResultCollectionsCannotChangeStoredEvidence() throws Exception {
        Path root = root(); for (int i = 0; i < 8; i++) Files.writeString(root.resolve("a" + i + ".py"), "");
        var scan = ProjectScan.read(root, ProjectScan.DEFAULT_BOUNDS, () -> {}); assertEquals(8, scan.matches().get(ProjectKind.PYTHON).files()); assertEquals(3, scan.matches().get(ProjectKind.PYTHON).examples().size());
        try { scan.matches().clear(); fail(); } catch (UnsupportedOperationException expected) { }
        try { scan.matches().get(ProjectKind.PYTHON).examples().clear(); fail(); } catch (UnsupportedOperationException expected) { }
    }
    @Test public void largeSparseNamedInputIsNotReadOrChanged() throws Exception {
        Path file = root().resolve("large.ipynb");
        try (var channel = Files.newByteChannel(file, java.util.Set.of(java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE))) { channel.position(64L * 1024 * 1024); channel.write(java.nio.ByteBuffer.wrap(new byte[]{42})); }
        var scan = ProjectScan.read(file.getParent(), ProjectScan.DEFAULT_BOUNDS, () -> {});
        assertEquals(1, scan.matches().get(ProjectKind.JUPYTER).files()); assertEquals(64L * 1024 * 1024 + 1, Files.size(file));
    }
    @Test public void plainNotesDoNotInventAProjectTechnology() throws Exception {
        Path root = root(); Files.writeString(root.resolve("notes.txt"), "Python Rust Nextflow");
        assertTrue(ProjectScan.read(root, ProjectScan.DEFAULT_BOUNDS, () -> {}).matches().isEmpty());
    }
    @Test public void linksCannotEscapeTheRootOrCreateCyclesInTheBoundedScan() throws Exception {
        Path root = root(); Path outside = temporary.newFolder("outside selected root").toPath(); Files.writeString(outside.resolve("foreign.rs"), ""); Files.writeString(root.resolve("owned.py"), "");
        Path escape = root.resolve("escape"); Path cycle = root.resolve("cycle");
        try {
            link(escape, outside); link(cycle, root);
            var scan = ProjectScan.read(root, ProjectScan.DEFAULT_BOUNDS, () -> {});
            assertFalse(scan.matches().containsKey(ProjectKind.RUST)); assertEquals(1, scan.matches().get(ProjectKind.PYTHON).files()); assertFalse(scan.limited());
            assertEquals("", Files.readString(outside.resolve("foreign.rs")));
        } finally { if (Files.exists(escape)) Files.delete(escape); if (Files.exists(cycle)) Files.delete(cycle); }
    }
    private static void link(Path path, Path destination) throws Exception {
        if (System.getProperty("os.name").startsWith("Windows")) {
            Process process = new ProcessBuilder("cmd.exe", "/d", "/c", "mklink", "/J", path.toString(), destination.toString()).redirectErrorStream(true).start();
            try { assertTrue(process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)); assertEquals(new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8), 0, process.exitValue()); }
            finally { if (process.isAlive()) process.destroyForcibly(); }
        } else Files.createSymbolicLink(path, destination);
    }
}
