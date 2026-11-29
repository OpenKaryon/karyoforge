package org.openkaryon.karyoforge.biology.study;

import com.intellij.execution.RunManager;
import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.FileEditorManagerTestCase;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

public final class StudyCreationIntegrationTest extends FileEditorManagerTestCase {
    private static LightProjectDescriptor descriptor;
    private String previousHeadless;
    @Override protected LightProjectDescriptor getProjectDescriptor() {
        if (descriptor == null) {
            var original = super.getProjectDescriptor();
            descriptor = new LightProjectDescriptor() { @Override public OpenProjectTask getOpenProjectOptions() { return original.getOpenProjectOptions(); } };
        }
        return descriptor;
    }
    @Override protected TempDirTestFixture createTempDirTestFixture() { return new TempDirTestFixtureImpl(); }
    @Override public void setUp() { super.setUp(); previousHeadless = System.getProperty("intellij.progress.task.ignoreHeadless"); System.setProperty("intellij.progress.task.ignoreHeadless", "true"); }
    @Override protected void tearDown() throws Exception {
        try { if (previousHeadless == null) System.clearProperty("intellij.progress.task.ignoreHeadless"); else System.setProperty("intellij.progress.task.ignoreHeadless", previousHeadless); }
        finally { super.tearDown(); }
    }

    public void testStudyActionBelongsToTheNativeWorkflowGroup() {
        var manager = ActionManager.getInstance();
        var action = manager.getAction("org.openkaryon.karyoforge.study.new");
        assertTrue(action instanceof NewStudyAction);
        assertTrue(Arrays.asList(((ActionGroup) manager.getAction("org.openkaryon.karyoforge.tools")).getChildren(null)).contains(action));
    }

    public void testDialogValidatesNamesAndAbsoluteParentsWithoutWritingOrCreatingAnEnvironment() throws Exception {
        var dialog = new StudyDialog(getProject());
        Path parent = myFixture.getTempDirFixture().findOrCreateDir("study parent").toNioPath();
        try {
            dialog.parent.setText(parent.toString());
            for (StudyTemplate template : StudyTemplate.values()) {
                dialog.template.setSelectedItem(template); dialog.name.setText("study-" + template.name());
                assertNull(dialog.doValidate()); assertEquals(template, dialog.choice().template());
            }
            dialog.name.setText("NUL.txt"); assertNotNull(dialog.doValidate());
            dialog.name.setText("valid"); dialog.parent.setText("relative/path"); assertNotNull(dialog.doValidate());
            dialog.parent.setText(""); assertNotNull(dialog.doValidate());
        } finally { Disposer.dispose(dialog.getDisposable()); }
        try (var files = Files.list(parent)) { assertEquals(0, files.count()); }
    }

    public void testBackgroundCreationOpensOnlyTheReadmeAndLeavesRunConfigurationsUnchanged() throws Exception {
        Path parent = myFixture.getTempDirFixture().findOrCreateDir("new studies").toNioPath();
        var runs = RunManager.getInstance(getProject()).getAllSettings();
        for (StudyTemplate template : StudyTemplate.values()) {
            String name = "study-" + template.name();
            var future = NewStudyAction.start(getProject(), new StudyDialog.Choice(parent, name, template));
            PlatformTestUtil.waitWithEventsDispatching("Study creation completes", future::isDone, 30);
            Path created = future.join();
            assertEquals(parent.toRealPath().resolve(name), created);
            assertEquals(created.resolve("README.md"), FileEditorManager.getInstance(getProject()).getSelectedFiles()[0].toNioPath());
            assertTrue(Files.exists(created.resolve("analysis.ipynb")));
            assertFalse(Files.exists(created.resolve("results"))); assertFalse(Files.exists(created.resolve(".venv")));
        }
        assertEquals(runs, RunManager.getInstance(getProject()).getAllSettings());
    }
}
