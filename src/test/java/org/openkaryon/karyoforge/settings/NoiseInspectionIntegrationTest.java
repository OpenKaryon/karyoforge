package org.openkaryon.karyoforge.settings;

import com.intellij.ide.scratch.ScratchFileService;
import com.intellij.ide.scratch.ScratchRootType;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.fileEditor.impl.InconsistentLineSeparatorsInspection;
import com.intellij.openapi.roots.GeneratedSourcesFilter;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiManager;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.python.PythonLanguage;
import com.jetbrains.python.inspections.PyPep8Inspection;
import com.jetbrains.python.inspections.PyPep8NamingInspection;
import com.jetbrains.python.inspections.unusedLocal.PyUnusedLocalInspection;
import com.jetbrains.python.inspections.PyUnusedImportsInspection;
import com.jetbrains.python.inspections.unresolvedReference.PyUnresolvedReferencesInspection;
import org.jetbrains.jps.model.java.JavaSourceRootProperties;
import org.jetbrains.jps.model.java.JavaSourceRootType;

import java.util.ArrayList;
import java.util.List;

public final class NoiseInspectionIntegrationTest extends BasePlatformTestCase {
    private EditorPreferences.Snapshot previousState;
    private final List<VirtualFile> scratches = new ArrayList<>();

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        previousState = EditorPreferences.getInstance().getState();
        EditorPreferences.getInstance().setReduceInspectionNoiseEnabled(true);
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            EditorPreferences.getInstance().loadState(previousState);
            for (VirtualFile file : scratches) {
                if (file.isValid()) WriteAction.run(() -> file.delete(this));
            }
        } finally {
            super.tearDown();
        }
    }

    public void testScratchStyleAndUnusedChecksCanBeRestoredWithoutHidingErrors() {
        VirtualFile scratch = scratch("scratch.py", "import os\nmissing_name()\n");
        var file = PsiManager.getInstance(getProject()).findFile(scratch);
        assertNotNull(file);
        var element = file.findElementAt(1);
        assertTrue(new PyUnusedImportsInspection().isSuppressedFor(element));
        assertTrue(new PyPep8Inspection().isSuppressedFor(element));
        assertTrue(new PyPep8NamingInspection().isSuppressedFor(element));
        assertTrue(new PyUnusedLocalInspection().isSuppressedFor(element));
        assertFalse("Unresolved references must remain visible", new PyUnresolvedReferencesInspection().isSuppressedFor(element));
        EditorPreferences.getInstance().setReduceInspectionNoiseEnabled(false);
        assertFalse(new PyUnusedImportsInspection().isSuppressedFor(element));
        assertFalse(new PyPep8Inspection().isSuppressedFor(element));
        assertFalse(new PyPep8NamingInspection().isSuppressedFor(element));
        assertFalse(new PyUnusedLocalInspection().isSuppressedFor(element));
    }

    public void testOrdinarySourcesRetainInspections() {
        myFixture.configureByText("normal.py", "import os\n");
        var element = myFixture.getFile().findElementAt(1);
        assertFalse(new PyUnusedImportsInspection().isSuppressedFor(element));
        assertFalse(new PyPep8Inspection().isSuppressedFor(element));
        assertFalse(new PyPep8NamingInspection().isSuppressedFor(element));
        assertFalse(new PyUnusedLocalInspection().isSuppressedFor(element));
    }

    public void testGeneratedRootUsesNativeClassification() {
        var file = myFixture.addFileToProject("generated/generated.py", "import os\n");
        var root = file.getVirtualFile().getParent();
        PsiTestUtil.addSourceRoot(getModule(), root, JavaSourceRootType.SOURCE, new JavaSourceRootProperties("", true));
        try {
            assertTrue(GeneratedSourcesFilter.isGeneratedSourceByAnyFilter(file.getVirtualFile(), getProject()));
            assertTrue(new PyUnusedImportsInspection().isSuppressedFor(file.findElementAt(1)));
            assertFalse(new PyUnresolvedReferencesInspection().isSuppressedFor(file.findElementAt(1)));
        } finally {
            PsiTestUtil.removeSourceRoot(getModule(), root);
        }
    }

    public void testUnknownTextFilesSuppressFormattingCheckOnly() {
        myFixture.configureByText("unknown.karyoforge-unknown", "some text\n");
        var element = myFixture.getFile().findElementAt(1);
        assertTrue(new InconsistentLineSeparatorsInspection().isSuppressedFor(element));
        EditorPreferences.getInstance().setReduceInspectionNoiseEnabled(false);
        assertFalse(new InconsistentLineSeparatorsInspection().isSuppressedFor(element));
    }

    public void testScratchSyntaxErrorsStillHighlight() {
        VirtualFile scratch = scratch("broken.py", "def broken(:\n    pass\n");
        myFixture.configureFromExistingVirtualFile(scratch);
        assertFalse("Parser errors must remain visible with noise reduction enabled", myFixture.doHighlighting().stream()
                .filter(info -> info.getSeverity().getName().equals("ERROR")).toList().isEmpty());
    }

    private VirtualFile scratch(String name, String text) {
        VirtualFile file = ScratchRootType.getInstance().createScratchFile(getProject(), "karyoforge-" + name,
                PythonLanguage.getInstance(), text, ScratchFileService.Option.create_new_always);
        assertNotNull(file);
        scratches.add(file);
        return file;
    }
}
