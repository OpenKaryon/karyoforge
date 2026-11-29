package org.openkaryon.karyoforge.biology.study;

import com.google.gson.JsonObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openkaryon.karyoforge.notebook.model.CellType;
import org.openkaryon.karyoforge.notebook.model.NotebookDocument;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.*;

public final class StudyScaffoldTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private Path parent() throws IOException { return temporary.newFolder("studies with spaces").toPath().toRealPath(); }
    private Path create(Path parent, String name, StudyTemplate template) throws IOException { return StudyScaffold.create(parent, name, template, () -> false); }
    private long count(Path directory) throws IOException { try (var children = Files.list(directory)) { return children.count(); } }
    private void refuses(Throwing operation) throws Exception { try { operation.run(); fail("Creation must be refused"); } catch (IOException expected) { assertNotNull(expected.getMessage()); } }
    private interface Throwing { void run() throws Exception; }

    @Test public void allTemplatesCreateOnlyTheirDocumentedTextFilesAndTwoUnexecutedNotebookCells() throws Exception {
        Path parent = parent();
        for (StudyTemplate template : StudyTemplate.values()) {
            Path root = create(parent, template.name(), template);
            try (var paths = Files.walk(root)) { assertEquals(template.files().size(), paths.filter(Files::isRegularFile).count()); }
            for (var entry : template.files().entrySet()) {
                if (!entry.getKey().endsWith(".ipynb")) assertEquals(entry.getValue(), Files.readString(root.resolve(entry.getKey())));
            }
            var notebook = NotebookDocument.parse(Files.readString(root.resolve("analysis.ipynb")));
            assertEquals(2, notebook.cells().size());
            assertEquals(CellType.MARKDOWN, notebook.cellAt(0).type());
            assertEquals(CellType.CODE, notebook.cellAt(1).type());
            assertTrue(notebook.cellAt(1).outputs().isEmpty());
            assertNull(notebook.cellAt(1).executionCount());
            assertFalse(Files.exists(root.resolve("results")));
            assertFalse(Files.exists(root.resolve(".idea")));
            assertFalse(Files.exists(root.resolve(".venv")));
        }
    }

    @Test public void notebookEditingRetainsResearchMetadataWithoutRunningCells() throws Exception {
        for (StudyTemplate template : StudyTemplate.values()) {
            var notebook = NotebookDocument.parse(template.files().get("analysis.ipynb"));
            var metadata = new JsonObject(); var research = new JsonObject();
            research.addProperty("sample", "sample-🧬"); metadata.add("research", research);
            notebook.setMetadata(metadata);
            notebook.setSource(notebook.cellAt(1).id(), notebook.cellAt(1).source() + "\n# explicit edit");
            var saved = NotebookDocument.parse(notebook.toJson());
            assertEquals(metadata, saved.metadata());
            assertTrue(saved.cellAt(1).source().endsWith("# explicit edit"));
            assertTrue(saved.cellAt(1).outputs().isEmpty()); assertNull(saved.cellAt(1).executionCount());
        }
    }

    @Test public void existingFilesAndFoldersKeepAllUserBytes() throws Exception {
        Path parent = parent(); Path directory = Files.createDirectory(parent.resolve("existing"));
        Files.writeString(directory.resolve("README.md"), "user notes");
        refuses(() -> create(parent, "existing", StudyTemplate.SEQUENCE_QC));
        assertEquals("user notes", Files.readString(directory.resolve("README.md"))); assertEquals(1, count(directory));
        Files.writeString(parent.resolve("file"), "user file");
        refuses(() -> create(parent, "file", StudyTemplate.VARIANT_REVIEW));
        assertEquals("user file", Files.readString(parent.resolve("file")));
    }

    @Test public void unsafePortableNamesAreRejectedBeforeAnyWrite() throws Exception {
        Path parent = parent();
        for (String name : new String[]{null, "", " ", ".", "..", "../escape", "x/escape", "x\\escape", "C:\\escape", "/absolute", " study", "study ", "study.", "NUL", "con.txt", "COM1", "LPT9.log", "COM¹.txt", "con .txt", "x:y", "x\u0000y", "x\u007fy", "x\ud800", "x".repeat(256)}) {
            assertFalse(String.valueOf(name), StudyScaffold.validName(name));
            try { create(parent, name, StudyTemplate.SEQUENCE_QC); fail("Unsafe name accepted"); }
            catch (IllegalArgumentException expected) { }
        }
        assertEquals(0, count(parent));
        for (String name : List.of("study-01", "RNA seq", "study-🧬", "COM10", "study.v2")) assertTrue(name, StudyScaffold.validName(name));
    }

    @Test public void cancellationBeforeCreationLeavesNoFolder() throws Exception {
        Path parent = parent();
        try { StudyScaffold.create(parent, "cancelled", StudyTemplate.SEQUENCE_QC, () -> true); fail(); }
        catch (StudyScaffold.Cancelled expected) { assertNull(expected.createdDirectory()); }
        assertEquals(0, count(parent));
    }

    @Test public void cancellationRetainsPartialFilesAndNamesTheExactNewFolder() throws Exception {
        Path parent = parent(); Path target = parent.resolve("partial");
        try { StudyScaffold.create(parent, "partial", StudyTemplate.SEQUENCE_QC, () -> Files.exists(target.resolve(".gitignore"))); fail(); }
        catch (StudyScaffold.Cancelled expected) { assertEquals(target, expected.createdDirectory()); assertTrue(expected.getMessage().contains(target.toString())); }
        assertEquals(StudyTemplate.SEQUENCE_QC.files().get(".gitignore"), Files.readString(target.resolve(".gitignore")));
        assertFalse(Files.exists(target.resolve("README.md")));
    }

    @Test public void targetCreatedDuringTheInitialCheckIsNeverAdopted() throws Exception {
        Path parent = parent(); Path target = parent.resolve("concurrent");
        refuses(() -> StudyScaffold.create(parent, "concurrent", StudyTemplate.SEQUENCE_QC, () -> {
            try { Files.createDirectory(target); Files.writeString(target.resolve("sentinel"), "user"); }
            catch (IOException failure) { throw new AssertionError(failure); } return false;
        }));
        assertEquals(1, count(target)); assertEquals("user", Files.readString(target.resolve("sentinel")));
    }

    @Test public void concurrentlyCreatedFileIsNotOverwritten() throws Exception {
        Path parent = parent(); Path target = parent.resolve("concurrent-file"); var inserted = new AtomicBoolean();
        refuses(() -> StudyScaffold.create(parent, target.getFileName().toString(), StudyTemplate.SEQUENCE_QC, () -> {
            if (Files.exists(target) && inserted.compareAndSet(false, true)) {
                try { Files.writeString(target.resolve(".gitignore"), "user file"); } catch (IOException failure) { throw new AssertionError(failure); }
            } return false;
        }));
        assertEquals("user file", Files.readString(target.resolve(".gitignore"))); assertEquals(1, count(target));
    }

    @Test public void replacementOfTheNewRootStopsAllLaterWrites() throws Exception {
        Path parent = parent(); Path target = parent.resolve("replace-root"); Path moved = parent.resolve("retained-root"); var replaced = new AtomicBoolean();
        refuses(() -> StudyScaffold.create(parent, target.getFileName().toString(), StudyTemplate.SEQUENCE_QC, () -> {
            if (Files.exists(target.resolve(".gitignore")) && replaced.compareAndSet(false, true)) {
                try { Files.move(target, moved); Files.createDirectory(target); Files.writeString(target.resolve("sentinel"), "replacement"); }
                catch (IOException failure) { throw new AssertionError(failure); }
            } return false;
        }));
        assertEquals(1, count(target)); assertFalse(Files.exists(moved.resolve("README.md")));
    }

    @Test public void replacementOfAnOwnedChildDirectoryIsRejected() throws Exception {
        Path parent = parent(); Path target = parent.resolve("replace-child"); var replaced = new AtomicBoolean();
        refuses(() -> StudyScaffold.create(parent, target.getFileName().toString(), StudyTemplate.SEQUENCE_QC, () -> {
            if (Files.exists(target.resolve("data/README.md")) && replaced.compareAndSet(false, true)) {
                try { Files.move(target.resolve("data"), target.resolve("retained-data")); Files.createDirectory(target.resolve("data")); Files.writeString(target.resolve("data/sentinel"), "replacement"); }
                catch (IOException failure) { throw new AssertionError(failure); }
            } return false;
        }));
        assertEquals(1, count(target.resolve("data"))); assertFalse(Files.exists(target.resolve("retained-data/sequences.fa")));
    }

    @Test public void unownedChildDirectoryIsNeverAdopted() throws Exception {
        Path parent = parent(); Path target = parent.resolve("injected-child"); var inserted = new AtomicBoolean();
        refuses(() -> StudyScaffold.create(parent, target.getFileName().toString(), StudyTemplate.SEQUENCE_QC, () -> {
            if (Files.exists(target.resolve("README.md")) && inserted.compareAndSet(false, true)) {
                try { Files.createDirectory(target.resolve("data")); Files.writeString(target.resolve("data/sentinel"), "user"); }
                catch (IOException failure) { throw new AssertionError(failure); }
            } return false;
        }));
        assertEquals(1, count(target.resolve("data"))); assertEquals("user", Files.readString(target.resolve("data/sentinel")));
    }

    @Test public void directoryLinksCannotRedirectLaterTemplateWrites() throws Exception {
        Path parent = parent(); Path target = parent.resolve("linked-child");
        Path outside = Files.createDirectory(parent.resolve("unrelated")); Files.writeString(outside.resolve("sentinel"), "user");
        Path link = target.resolve("data"); var inserted = new AtomicBoolean();
        try {
            refuses(() -> StudyScaffold.create(parent, target.getFileName().toString(), StudyTemplate.SEQUENCE_QC, () -> {
                if (Files.exists(target.resolve("data/README.md")) && inserted.compareAndSet(false, true)) {
                    try {
                        Files.move(link, target.resolve("retained-data"));
                        if (System.getProperty("os.name").startsWith("Windows")) {
                            Process junction = new ProcessBuilder("cmd.exe", "/d", "/c", "mklink", "/J", link.toString(), outside.toString()).redirectErrorStream(true).start();
                            if (!junction.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) { junction.destroyForcibly(); throw new IOException("Junction fixture timed out"); }
                            if (junction.exitValue() != 0) throw new IOException(new String(junction.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                        } else Files.createSymbolicLink(link, outside);
                    } catch (IOException | InterruptedException failure) { throw new AssertionError(failure); }
                } return false;
            }));
            assertEquals(1, count(outside)); assertEquals("user", Files.readString(outside.resolve("sentinel")));
            assertFalse(Files.exists(outside.resolve("sequences.fa")));
        } finally { if (inserted.get() && Files.exists(link)) Files.delete(link); }
    }
}
