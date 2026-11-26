package org.openkaryon.karyoforge.notebook.editor;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import org.openkaryon.karyoforge.notebook.model.CellType;
import org.openkaryon.karyoforge.notebook.model.NotebookDocument;
import org.openkaryon.karyoforge.notebook.runtime.NotebookKernelSpec;
import org.openkaryon.karyoforge.notebook.runtime.NotebookRuntimePreferences;

import javax.swing.*;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class NotebookKernelspecIntegrationTest extends BasePlatformTestCase {
    private static final String NAME = "karyoforge-fixture-calculator";

    @Override protected TempDirTestFixture createTempDirTestFixture() { return new TempDirTestFixtureImpl(); }

    public void testExplicitDiscoveryAndRunningARegisteredNonPythonKernelAreSeparate() throws Exception {
        var model = NotebookDocument.create();
        var declaration = new JsonObject();
        declaration.addProperty("name", "calculator");
        var metadata = new JsonObject();
        metadata.add("language_info", declaration);
        model.setMetadata(metadata);
        model.insertCell(0, CellType.CODE, "add 19 23");
        var file = myFixture.addFileToProject("registered.ipynb", model.toJson()).getVirtualFile();
        var original = FileDocumentManager.getInstance().getDocument(file).getText();
        var directory = Path.of(file.getParent().getPath());
        var marker = directory.resolve("registered-kernel-started");
        String runtime = System.getProperty("karyoforge.notebook.python", "");
        assertFalse("The runtime test needs an owned Python with Jupyter installed", runtime.isBlank());
        Path selected = Path.of(runtime).toAbsolutePath();
        var helper = registerFixture(directory, selected, marker);
        var preferences = getProject().getService(NotebookRuntimePreferences.class);
        preferences.select(file.getUrl(), helper.toString());

        var editor = new NotebookEditor(getProject(), file);
        try {
            assertEquals(NotebookKernelSpec.EXACT_PYTHON, preferences.selectedKernel(file.getUrl()));
            button(editor, "Run cell 1").doClick();
            assertFalse("Python mode must refuse non-Python metadata", editor.hasOwnedKernelProcesses());
            assertEquals(original, FileDocumentManager.getInstance().getDocument(file).getText());

            button(editor, "Discover local kernels").doClick();
            var kernels = kernelChoices(editor.getComponent());
            assertNotNull(kernels);
            PlatformTestUtil.waitWithEventsDispatching("The owned kernelspec is discovered",
                    () -> find(kernels, NAME) != null, 30);
            assertNull("A malformed spec must be skipped", find(kernels, "karyoforge-malformed-fixture"));
            assertNull("The selector accepts only local provisioners", find(kernels, "karyoforge-custom-provisioner"));
            assertFalse(Files.exists(marker));
            assertEquals(NotebookKernelSpec.EXACT_PYTHON, preferences.selectedKernel(file.getUrl()));
            kernels.setSelectedItem(find(kernels, NAME));
            assertEquals(NAME, preferences.selectedKernel(file.getUrl()).name());
            assertFalse(Files.exists(marker));
            assertEquals(original, FileDocumentManager.getInstance().getDocument(file).getText());

            button(editor, "Run cell 1").doClick();
            PlatformTestUtil.waitWithEventsDispatching("The registered executable runs calculator code", () -> {
                try { return NotebookDocument.parse(FileDocumentManager.getInstance().getDocument(file).getText())
                        .cellAt(0).outputs().toString().contains("fixture answer: 42"); }
                catch (Exception pending) { return false; }
            }, 60);
            assertEquals(selected, Path.of(Files.readString(marker)).toAbsolutePath());
            var saved = NotebookDocument.parse(FileDocumentManager.getInstance().getDocument(file).getText());
            assertEquals(metadata, saved.metadata());
            assertEquals("add 19 23", saved.cellAt(0).source());
            assertEquals(Integer.valueOf(1), saved.cellAt(0).executionCount());

            kernels.setSelectedItem(NotebookKernelSpec.EXACT_PYTHON);
            PlatformTestUtil.waitWithEventsDispatching("Changing kernels stops the previous owned process",
                    () -> !editor.hasOwnedKernelProcesses(), 15);
            assertEquals(NotebookKernelSpec.EXACT_PYTHON, preferences.selectedKernel(file.getUrl()));
        } finally {
            Disposer.dispose(editor);
            PlatformTestUtil.waitWithEventsDispatching("The editor leaves no owned processes",
                    () -> !editor.hasOwnedKernelProcesses(), 15);
        }
    }

    public void testAnUnavailableRegisteredNameNeverStartsTheDefaultPythonKernel() throws Exception {
        var model = NotebookDocument.create();
        model.insertCell(0, CellType.CODE, "raise AssertionError('this must not execute')");
        var file = myFixture.addFileToProject("missing-kernelspec.ipynb", model.toJson()).getVirtualFile();
        var preferences = getProject().getService(NotebookRuntimePreferences.class);
        var runtime = System.getProperty("karyoforge.notebook.python", "");
        assertFalse(runtime.isBlank());
        preferences.select(file.getUrl(), runtime);
        var missing = new NotebookKernelSpec("karyoforge-missing-fixture", "Removed kernel", "python");
        preferences.selectKernel(file.getUrl(), missing);
        var document = FileDocumentManager.getInstance().getDocument(file);
        String original = document.getText();
        var editor = new NotebookEditor(getProject(), file);
        try {
            assertEquals(missing, kernelChoices(editor.getComponent()).getSelectedItem());
            button(editor, "Run cell 1").doClick();
            PlatformTestUtil.waitWithEventsDispatching("Missing kernelspec is reported without a fallback",
                    () -> labels(editor.getComponent()).contains("selected registered local kernel is missing"), 40);
            assertEquals(original, document.getText());
            assertEquals(missing, preferences.selectedKernel(file.getUrl()));
        } finally {
            Disposer.dispose(editor);
            PlatformTestUtil.waitWithEventsDispatching("The failed launch leaves no owned processes",
                    () -> !editor.hasOwnedKernelProcesses(), 15);
        }
    }

    public void testReopeningAServerNotebookRequiresAnExplicitConnection() throws Exception {
        var model = NotebookDocument.create();
        model.insertCell(0, CellType.CODE, "raise AssertionError('a saved address must not launch a kernel')");
        var file = myFixture.addFileToProject("remembered-server.ipynb", model.toJson()).getVirtualFile();
        var preferences = getProject().getService(NotebookRuntimePreferences.class);
        preferences.select(file.getUrl(), System.getProperty("karyoforge.notebook.python"));
        preferences.selectServer(file.getUrl(), "https://example.org/lab");
        var document = FileDocumentManager.getInstance().getDocument(file);
        String original = document.getText();
        var editor = new NotebookEditor(getProject(), file);
        try {
            assertTrue(labels(editor.getComponent()).contains("Reconnect to https://example.org/lab/"));
            button(editor, "Run cell 1").doClick();
            assertTrue(labels(editor.getComponent()).contains("Reconnect to the saved Jupyter server"));
            assertFalse(editor.hasOwnedKernelProcesses());
            assertEquals(original, document.getText());
            button(editor, "Use local kernel").doClick();
            assertTrue(preferences.serverUrl(file.getUrl()).isEmpty());
            assertFalse(editor.hasOwnedKernelProcesses());
        } finally { Disposer.dispose(editor); }
    }

    private static Path registerFixture(Path directory, Path python, Path marker) throws Exception {
        var prefix = directory.resolve("helper environment");
        capture(python, directory, "-m", "venv", "--without-pip", prefix.toString());
        var helper = prefix.resolve(System.getProperty("os.name").startsWith("Windows") ? "Scripts/python.exe" : "bin/python");
        var query = "import sysconfig; print(sysconfig.get_paths()['purelib'])";
        var packages = capture(python, directory, "-c", query);
        var site = Path.of(capture(helper, directory, "-c", query));
        assertTrue(site.toAbsolutePath().normalize().startsWith(prefix));
        Files.writeString(site.resolve("karyoforge-kernel-fixture.pth"), packages + System.lineSeparator());

        var fixture = directory.resolve("registered-calculator.py");
        try (var stream = NotebookKernelspecIntegrationTest.class.getResourceAsStream("/notebook/registered_calculator.py")) {
            assertNotNull(stream);
            Files.copy(stream, fixture);
        }
        var root = prefix.resolve("share/jupyter/kernels");
        var specification = Files.createDirectories(root.resolve(NAME)).resolve("kernel.json");
        var spec = Map.of("argv", List.of(python.toString(), "-I", fixture.toString(), "-f", "{connection_file}"),
                "display_name", "Fixture Calculator", "language", "calculator",
                "env", Map.of("KARYOFORGE_KERNEL_FIXTURE_MARKER", marker.toString()));
        var gson = new Gson();
        Files.writeString(specification, gson.toJson(spec));
        Files.writeString(Files.createDirectories(root.resolve("karyoforge-malformed-fixture")).resolve("kernel.json"), "not JSON");
        var unsupported = new java.util.HashMap<>(spec);
        unsupported.put("metadata", Map.of("kernel_provisioner", Map.of("provisioner_name", "a-custom-provisioner")));
        Files.writeString(Files.createDirectories(root.resolve("karyoforge-custom-provisioner")).resolve("kernel.json"),
                gson.toJson(unsupported));
        return helper;
    }

    private static String capture(Path python, Path directory, String... arguments) throws Exception {
        var command = new java.util.ArrayList<>(List.of(python.toString(), "-I"));
        command.addAll(List.of(arguments));
        var process = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true).start();
        try {
            assertTrue("Test interpreter did not finish setting up the isolated fixture", process.waitFor(25, TimeUnit.SECONDS));
            var output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(output, 0, process.exitValue());
            return output.strip();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    private static NotebookKernelSpec find(JComboBox<?> box, String name) {
        for (int index = 0; index < box.getItemCount(); index++) {
            if (box.getItemAt(index) instanceof NotebookKernelSpec spec && name.equals(spec.name())) return spec;
        }
        return null;
    }

    private static JComboBox<?> kernelChoices(Container root) {
        for (var child : root.getComponents()) {
            if (child instanceof JComboBox<?> choice
                    && "Notebook local kernel".equals(choice.getAccessibleContext().getAccessibleName())) return choice;
            if (child instanceof Container nested) {
                var found = kernelChoices(nested);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static JButton button(NotebookEditor editor, String name) {
        for (var component : com.intellij.util.ui.UIUtil.findComponentsOfType(editor.getComponent(), JButton.class)) {
            if (name.equals(component.getText()) || name.equals(component.getAccessibleContext().getAccessibleName())) return component;
        }
        throw new AssertionError("Missing notebook button " + name);
    }

    private static String labels(JComponent root) {
        return com.intellij.util.ui.UIUtil.findComponentsOfType(root, JLabel.class).stream()
                .map(JLabel::getText).filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.joining(" "));
    }
}
