package org.openkaryon.karyoforge.notebook.editor;

import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.roots.OrderRootType;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.testFramework.fixtures.EditorTestFixture;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.jetbrains.python.console.PydevConsoleRunner;
import com.jetbrains.python.psi.PyFile;
import com.jetbrains.python.psi.impl.PyBuiltinCache;
import com.jetbrains.python.sdk.PythonSdkType;
import org.openkaryon.karyoforge.notebook.model.CellType;
import org.openkaryon.karyoforge.notebook.model.NotebookDocument;
import org.openkaryon.karyoforge.notebook.runtime.NotebookKernelSpec;
import org.openkaryon.karyoforge.notebook.runtime.NotebookRuntimePreferences;

import java.nio.file.Files;
import java.util.Arrays;

public final class NotebookPythonCellsTest extends BasePlatformTestCase {
    private VirtualFile file;
    private NotebookEditor editor;
    private NotebookRuntimePreferences preferences;

    @Override protected TempDirTestFixture createTempDirTestFixture() { return new TempDirTestFixtureImpl(); }

    private void open() {
        var model = NotebookDocument.create();
        model.insertCell(0, CellType.CODE, "value = 1");
        model.insertCell(1, CellType.RAW, "untouched");
        String source = model.toJson();
        file = myFixture.addFileToProject("insight.ipynb", source).getVirtualFile();
        if (com.intellij.openapi.module.ModuleUtilCore.findModuleForFile(file, getProject()) == null) {
            com.intellij.testFramework.PsiTestUtil.addContentRoot(getModule(), file.getParent());
        }
        assertSame(getModule(), com.intellij.openapi.module.ModuleUtilCore.findModuleForFile(file, getProject()));
        preferences = getProject().getService(NotebookRuntimePreferences.class);
        editor = new NotebookEditor(getProject(), file);
        Disposer.register(getTestRootDisposable(), editor);
        assertFalse(editor.hasOwnedKernelProcesses());
        assertEquals(source, FileDocumentManager.getInstance().getDocument(file).getText());
    }

    private Editor cell() {
        return Arrays.stream(EditorFactory.getInstance().getAllEditors())
                .filter(item -> item.getProject() == getProject() && item.getContentComponent() == editor.getPreferredFocusedComponent())
                .findFirst().orElseThrow();
    }

    private PyFile python() {
        var psi = PsiDocumentManager.getInstance(getProject()).getPsiFile(cell().getDocument());
        assertInstanceOf(psi, PyFile.class);
        assertSame(getModule(), com.intellij.openapi.module.ModuleUtilCore.findModuleForPsiElement(psi));
        return (PyFile) psi;
    }

    private void complete(String code, String expected) {
        var source = cell();
        WriteCommandAction.runWriteCommandAction(getProject(), () -> source.getDocument().setText(code.replace("<caret>", "")));
        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
        source.getCaretModel().moveToOffset(code.indexOf("<caret>"));
        var fixture = new EditorTestFixture(getProject(), source, python().getVirtualFile());
        try {
            var variants = fixture.completeBasic();
            int lineStart = code.lastIndexOf('\n', code.indexOf("<caret>")) + 1;
            assertTrue("Missing completion " + expected + " in " + source.getDocument().getText() + " variants "
                    + (variants == null ? "auto-insert" : Arrays.toString(variants)), variants == null
                    ? source.getDocument().getText().substring(lineStart).contains(expected)
                    : Arrays.stream(variants).anyMatch(v -> expected.equals(v.getLookupString())));
        } finally { com.intellij.codeInsight.lookup.LookupManager.getInstance(getProject()).hideActiveLookup(); }
        assertFalse(editor.hasOwnedKernelProcesses());
    }

    private Sdk sdk(String name, String marker) throws Exception {
        var root = Files.createTempDirectory("notebook-sdk-fixture-");
        Disposer.register(getTestRootDisposable(), () ->
                assertTrue(com.intellij.openapi.util.io.FileUtil.delete(root.toFile())));
        // Non-executable stand-ins. Code insight must use cached declarations only.
        var executable = Files.createFile(root.resolve(System.getProperty("os.name").startsWith("Windows") ? "python.exe" : "python"));
        Files.writeString(root.resolve("fixture_library.py"), "def answer_" + marker + "():\n    return 42\n");
        Files.writeString(root.resolve("builtins.pyi"), "class object: ...\nclass str(object): ...\n"
                + "class int(object):\n    def builtin_" + marker + "(self) -> str: ...\n");
        com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess.allowRootAccess(getTestRootDisposable(), root.toString());
        var library = com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root);
        assertNotNull(library);
        assertNotNull(library.findChild("builtins.pyi"));
        var sdk = ProjectJdkTable.getInstance().createSdk(name, PythonSdkType.getInstance());
        WriteAction.run(() -> {
            var model = sdk.getSdkModificator();
            model.setHomePath(executable.toString());
            model.setVersionString(marker.equals("alpha") ? "Python 3.11" : "Python 3.12");
            model.addRoot(library, OrderRootType.CLASSES);
            model.commitChanges();
            ProjectJdkTable.getInstance().addJdk(sdk, getTestRootDisposable());
        });
        return sdk;
    }

    private void choose(String path) {
        preferences.select(file.getUrl(), path);
        editor.selectNotify();
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
    }

    public void testNativeCompletionOnTheActualCellDocument() throws Exception {
        open();
        complete("def notebook_answer():\n    return 42\nnotebook_ans<caret>", "notebook_answer");
        var saved = NotebookDocument.parse(FileDocumentManager.getInstance().getDocument(file).getText());
        assertEquals("untouched", saved.cellAt(1).source());
    }

    public void testModuleAndSelectedSdkHaveIndependentImports() throws Exception {
        withSdks((a, b) -> {
            assertSame(a, python().getCopyableUserData(PydevConsoleRunner.CONSOLE_SDK));
            complete("from fixture_library import answer_al<caret>", "answer_alpha");
            var old = cell();
            choose(b.getHomePath());
            assertTrue(old.isDisposed());
            assertSame(b, python().getCopyableUserData(PydevConsoleRunner.CONSOLE_SDK));
            complete("from fixture_library import answer_be<caret>", "answer_beta");
            choose(null);
            complete("from fixture_library import answer_al<caret>", "answer_alpha");
        });
    }

    public void testUnavailableAndRegisteredKernelsDoNotInheritHelperLibraries() throws Exception {
        withSdks((a, b) -> {
            int count = ProjectJdkTable.getInstance().getAllJdks().length;
            choose(NotebookRuntimePreferences.NONE);
            assertNotSame(a, python().getCopyableUserData(PydevConsoleRunner.CONSOLE_SDK));
            choose(b.getHomePath());
            preferences.selectKernel(file.getUrl(), new NotebookKernelSpec("external", "External", "python"));
            editor.selectNotify();
            assertNotSame(b, python().getCopyableUserData(PydevConsoleRunner.CONSOLE_SDK));
            preferences.selectKernel(file.getUrl(), new NotebookKernelSpec("stats", "Stats", "r"));
            editor.selectNotify();
            assertFalse(PsiDocumentManager.getInstance(getProject()).getPsiFile(cell().getDocument()) instanceof PyFile);
            preferences.selectServer(file.getUrl(), "http://127.0.0.1:49123/");
            editor.selectNotify();
            assertFalse(PsiDocumentManager.getInstance(getProject()).getPsiFile(cell().getDocument()) instanceof PyFile);
            assertEquals(count, ProjectJdkTable.getInstance().getAllJdks().length);
        });
    }

    public void testQuotedLocalClass() throws Exception {
        withSdks((a, b) -> {
            choose(b.getHomePath());
            complete("class LocalValue:\n    def local_answer(self):\n        return 42\n"
                    + "def takes(value: \"LocalValue\"):\n    value.local_<caret>", "local_answer");
        });
    }

    public void testSelectedSdkElement() throws Exception {
        withSdks((a, b) -> {
            choose(b.getHomePath());
            assertSame(b, com.jetbrains.python.sdk.PythonSdkUtil.findPythonSdk(python().getFirstChild()));
        });
    }

    public void testNormalPythonAndDebuggerFragmentsIgnoreUnrelatedConsoleMetadata() throws Exception {
        withSdks((a, b) -> {
            var ordinary = myFixture.addFileToProject("ordinary.py", "value = 1");
            var debugger = new com.jetbrains.python.psi.impl.PyExpressionCodeFragmentImpl(getProject(), "debugger.py", "1", true);
            debugger.setContext(com.intellij.psi.PsiManager.getInstance(getProject()).findFile(file));
            for (var item : java.util.List.of(ordinary, debugger)) {
                item.putCopyableUserData(PydevConsoleRunner.CONSOLE_SDK, b);
                assertSame(a, com.jetbrains.python.sdk.PythonSdkUtil.findPythonSdk(item));
                assertSame(a, PyBuiltinCache.findSdkForFile(item));
            }
        });
    }

    public void testMissingSdkAndKernelChangesCannotBorrowModuleBuiltins() throws Exception {
        withSdks((a, b) -> {
            choose(file.getPath() + ".missing");
            var isolated = PyBuiltinCache.findSdkForFile(python());
            assertNotNull(isolated);
            assertNotSame(a, isolated);
            assertEquals(0, isolated.getRootProvider().getFiles(OrderRootType.CLASSES).length);
            python().putCopyableUserData(PydevConsoleRunner.CONSOLE_SDK, null);
            assertNull(PyBuiltinCache.findSdkForFile(python()));
        });
    }

    public void testSdkRootChangeRefreshesCompletion() throws Exception {
        withSdks((a, b) -> {
            choose(b.getHomePath());
            var old = cell();
            WriteAction.run(() -> {
                var replacement = a.getRootProvider().getFiles(OrderRootType.CLASSES)[0];
                var model = b.getSdkModificator();
                model.removeAllRoots();
                model.addRoot(replacement, OrderRootType.CLASSES);
                model.commitChanges();
            });
            PlatformTestUtil.waitWithEventsDispatching("Replace cell roots", old::isDisposed, 5);
            assertSame(b, PyBuiltinCache.findSdkForFile(python()));
            complete("value = 1\nvalue.builtin_<caret>", "builtin_alpha");
        });
    }

    public void testSdkVersionRefreshWithoutLosingCellText() throws Exception {
        withSdks((a, b) -> {
            choose(b.getHomePath());
            assertEquals("3.12", python().getLanguageLevel().toPythonVersion());
            var old = cell();
            WriteAction.run(() -> {
                var model = b.getSdkModificator();
                model.setVersionString("Python 3.11");
                model.commitChanges();
            });
            PlatformTestUtil.waitWithEventsDispatching("Refresh cell SDK", old::isDisposed, 5);
            assertEquals("3.11", python().getLanguageLevel().toPythonVersion());
            assertEquals("value = 1", cell().getDocument().getText());
        });
    }

    public void testSelectedSdkBuiltinCache() throws Exception {
        withSdks((a, b) -> {
            assertSame(a, PyBuiltinCache.findSdkForFile(python()));
            choose(b.getHomePath());
            assertSame(b, PyBuiltinCache.findSdkForFile(python()));
        });
    }

    public void testSelectedSdkIntegerType() throws Exception {
        withSdks((a, b) -> {
            complete("value = 1\nvalue.builtin_<caret>", "builtin_alpha");
            choose(b.getHomePath());
            complete("value = 1\nvalue.builtin_<caret>", "builtin_beta");
        });
    }

    public void testSelectedSdkQuotedBuiltinType() throws Exception {
        withSdks((a, b) -> {
            choose(b.getHomePath());
            complete("def takes(value: \"int\"):\n    value.builtin_<caret>", "builtin_beta");
        });
    }

    private void withSdks(java.util.function.BiConsumer<Sdk, Sdk> checks) throws Exception {
        var roots = ModuleRootManager.getInstance(getModule());
        var previous = roots.getSdk();
        boolean inherited = roots.isSdkInherited();
        var a = sdk("Notebook A", "alpha");
        var b = sdk("Notebook B", "beta");
        try {
            WriteAction.run(() -> ModuleRootModificationUtil.setModuleSdk(getModule(), a));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            open();
            checks.accept(a, b);
            assertSame(a, roots.getSdk());
            assertFalse(editor.hasOwnedKernelProcesses());
        } finally {
            WriteAction.run(() -> {
                var model = roots.getModifiableModel();
                if (inherited) model.inheritSdk(); else model.setSdk(previous);
                model.commit();
            });
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        }
    }
}
