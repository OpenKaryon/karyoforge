package org.openkaryon.karyoforge.settings;

import com.intellij.codeInsight.daemon.impl.analysis.FileHighlightingSetting;
import com.intellij.codeInsight.daemon.impl.analysis.HighlightingLevelManager;
import com.intellij.codeInsight.daemon.impl.analysis.HighlightingSettingsPerFile;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.xmlb.XmlSerializer;
import com.jetbrains.python.psi.PyFunction;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

public final class PythonHighlightingDefaultsIntegrationTest extends BasePlatformTestCase {
    private EditorPreferences.Snapshot previous;

    @Override protected void setUp() throws Exception {
        super.setUp();
        previous = EditorPreferences.getInstance().getState();
        EditorPreferences.getInstance().setLightweightPythonAnalysisEnabled(true);
    }

    @Override protected void tearDown() throws Exception {
        try { EditorPreferences.getInstance().loadState(previous); }
        finally { super.tearDown(); }
    }

    public void testNativeSyntaxLevelAndOptOutWithoutChangingProfile() {
        myFixture.configureByText("analysis.py", "unresolved_name()\n");
        var manager = HighlightingLevelManager.getInstance(getProject());
        assertTrue(manager.shouldHighlight(myFixture.getFile()));
        assertFalse(manager.shouldInspect(myFixture.getFile()));
        EditorPreferences.getInstance().setLightweightPythonAnalysisEnabled(false);
        assertTrue("Normal analysis must return for the same file", manager.shouldInspect(myFixture.getFile()));
    }

    public void testExplicitLevelHasPriority() {
        var file = myFixture.configureByText("explicit.py", "unresolved_name()\n");
        var levels = HighlightingSettingsPerFile.getInstance(getProject());
        levels.setHighlightingSettingForRoot(file, FileHighlightingSetting.FORCE_HIGHLIGHTING);
        assertTrue(levels.shouldInspect(file));
        levels.setHighlightingSettingForRoot(file, FileHighlightingSetting.SKIP_HIGHLIGHTING);
        assertFalse(levels.shouldHighlight(file));
    }

    public void testSyntaxErrorsStillHighlight() {
        myFixture.configureByText("broken.py", "def broken(:\n    pass\n");
        assertTrue(myFixture.doHighlighting().stream().anyMatch(i -> i.getSeverity().getName().equals("ERROR")));
    }

    public void testBackgroundInspectionVisitorsAreNotBuilt() {
        var calls = new AtomicInteger();
        myFixture.enableInspections(new LocalInspectionTool() {
            @Override public @NotNull String getShortName() { return "KaryoForgeAnalysisProbe"; }
            @Override public @NotNull String getDisplayName() { return "KaryoForge analysis probe"; }
            @Override public @NotNull String getGroupDisplayName() { return "KaryoForge"; }
            @Override public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean onTheFly) {
                calls.incrementAndGet();
                return PsiElementVisitor.EMPTY_VISITOR;
            }
        });
        myFixture.configureByText("visitors.py", "value = 42\n");
        myFixture.doHighlighting();
        assertEquals("Syntax mode must skip inspection work, not only hide its diagnostics", 0, calls.get());
        EditorPreferences.getInstance().setLightweightPythonAnalysisEnabled(false);
        com.intellij.codeInsight.daemon.DaemonCodeAnalyzer.getInstance(getProject()).restart();
        myFixture.doHighlighting();
        assertTrue("The probe must execute after opting back into inspections", calls.get() > 0);
    }

    public void testCompletionAndCrossModuleNavigationStillWork() {
        myFixture.addFileToProject("helpers.py", "def helper_value():\n    return 42\n");
        myFixture.configureByText("complete.py", "from helpers import helper_<caret>\n");
        var variants = myFixture.completeBasic();
        assertTrue("Local module completion must work at Syntax level", variants == null
                ? myFixture.getFile().getText().contains("helper_value")
                : Arrays.stream(variants).anyMatch(v -> v.getLookupString().equals("helper_value")));
        myFixture.configureByText("navigate.py", "from helpers import helper_value\nhelper_<caret>value()\n");
        var reference = myFixture.getReferenceAtCaretPosition();
        assertNotNull(reference);
        assertInstanceOf(reference.resolve(), PyFunction.class);
        assertEquals("helpers.py", reference.resolve().getContainingFile().getName());
    }

    public void testDefaultAndPersistedOptOut() {
        var state = new EditorPreferences.Snapshot();
        assertTrue(state.lightweightPythonAnalysisEnabled);
        state.lightweightPythonAnalysisEnabled = false;
        var restored = XmlSerializer.deserialize(XmlSerializer.serialize(state), EditorPreferences.Snapshot.class);
        assertFalse(restored.lightweightPythonAnalysisEnabled);
    }

    public void testOtherLanguagesKeepTheirAnalysis() {
        myFixture.configureByText("metadata.json", "{\"x\": 1}\n");
        assertTrue(HighlightingLevelManager.getInstance(getProject()).shouldInspect(myFixture.getFile()));
    }
}
