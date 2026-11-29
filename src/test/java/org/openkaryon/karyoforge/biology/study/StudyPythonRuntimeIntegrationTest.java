package org.openkaryon.karyoforge.biology.study;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openkaryon.karyoforge.notebook.model.NotebookDocument;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** Uses only the explicitly supplied existing Python, with no package installation. */
public final class StudyPythonRuntimeIntegrationTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void generatedScriptsAndNotebookExamplesExecuteAgainstTheSameInputs() throws Exception {
        Path parent = temporary.newFolder("runtime studies with spaces").toPath();
        Path sequence = StudyScaffold.create(parent, "sequence study", StudyTemplate.SEQUENCE_QC, () -> false);
        Path variants = StudyScaffold.create(parent, "variant study", StudyTemplate.VARIANT_REVIEW, () -> false);
        assertEquals("3", run(sequence, "scripts/count_sequences.py"));
        assertEquals("2", run(variants, "scripts/count_variants.py"));
        for (var entry : java.util.Map.of(sequence, 3, variants, 2).entrySet()) {
            var notebook = NotebookDocument.parse(Files.readString(entry.getKey().resolve("analysis.ipynb")));
            String source = notebook.cellAt(1).source() + "\nassert count == " + entry.getValue();
            assertEquals("", run(entry.getKey(), "-c", source));
            assertTrue(notebook.cellAt(1).outputs().isEmpty()); assertNull(notebook.cellAt(1).executionCount());
            assertFalse(Files.exists(entry.getKey().resolve("results")));
        }
        Path expression = StudyScaffold.create(parent, "expression study", StudyTemplate.EXPRESSION_COUNTS, () -> false);
        var notebook = NotebookDocument.parse(Files.readString(expression.resolve("analysis.ipynb")));
        assertEquals("", run(expression, "-c", notebook.cellAt(1).source() + "\nassert [int(r['sample_a']) + int(r['sample_b']) for r in rows] == [22, 12, 2]"));
    }

    private String run(Path cwd, String... arguments) throws Exception {
        String executable = System.getProperty("karyoforge.python.executable", "");
        assertFalse("Supply -PpythonExecutable for actual generated-script acceptance", executable.isBlank());
        var command = new java.util.ArrayList<String>(); command.add(executable); command.add("-I"); command.addAll(java.util.List.of(arguments));
        Process process = new ProcessBuilder(command).directory(cwd.toFile()).redirectErrorStream(true).start();
        try {
            assertTrue("Tiny generated script finishes", process.waitFor(15, TimeUnit.SECONDS));
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(output, 0, process.exitValue()); return output.strip();
        } finally { if (process.isAlive()) process.destroyForcibly(); }
    }
}
