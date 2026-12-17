package org.openkaryon.karyoforge.setup;

import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.projectRoots.JavaSdk;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.testFramework.HeavyPlatformTestCase;
import com.intellij.openapi.util.Disposer;
import org.openkaryon.karyoforge.NativePanelEvidence;

import javax.swing.*;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class MixedProjectSetupTest extends HeavyPlatformTestCase {
    private static <T extends JComponent> T control(Container parent, Class<T> type, String name) {
        for (var child : parent.getComponents()) {
            if (type.isInstance(child) && name.equals(child.getAccessibleContext().getAccessibleName())) return type.cast(child);
            if (child instanceof Container container) {
                var match = control(container, type, name);
                if (match != null) return match;
            }
        }
        return null;
    }

    public void testDraftKeepsExecutableSeparateFromMetadataAndLimitsModuleChanges() throws Exception {
        var root = createTempDirectory().toPath();
        var other = createModule("analysis");
        ModuleRootModificationUtil.setModuleSdk(getModule(), null);
        ModuleRootModificationUtil.updateModel(other, model -> model.setInvalidSdk("Moved venv", "Python SDK"));
        var item = python(root);
        var scan = ProjectAssessment.read(getProject(), root, new SetupTools(Map.of(), root, true), false, () -> {}).scan();
        var executable = root.resolve("Проект с пробелами").resolve(".venv/Scripts/python.exe");
        var candidate = new SetupPython.Candidate(executable, SetupPython.Source.PROJECT_ENVIRONMENT,
                new SetupPython.Probe("3.12.4", true));
        var python = new ProjectAssessment.Item(item.kind(), item.evidence(), item.state(), item.status(),
                List.of(candidate), item.modules(), item.executables(), item.arguments(), item.javas(),
                item.runs(), item.profile(), item.nextflowCommand());
        var dialog = new ProjectSetupDialog(getProject(), new ProjectAssessment.Result(List.of(python), scan));
        try {
            var panel = dialog.createCenterPanel();
            var field = control(panel, javax.swing.text.JTextComponent.class, "Setup Python executable");
            var info = control(panel, JLabel.class, "Setup Python details");
            assertEquals(executable.toString(), field.getText());
            assertTrue(info.getText().contains("3.12.4"));
            assertTrue(info.getText().contains("Jupyter kernel ready"));
            assertEquals(2, ((ProjectSetupApplier.PythonChoice) assertOneElement(dialog.selectedChoices())).modules().size());
            NativePanelEvidence.capture(panel, "setup", 780);
            var custom = root.resolve("другое окружение ".repeat(9)).resolve("python.exe");
            field.setText(custom.toString());
            assertEquals("Custom path · Not checked", info.getText());
            control(panel, JButton.class, "Clear selection").doClick(0);
            assertTrue(((ProjectSetupApplier.PythonChoice) assertOneElement(dialog.selectedChoices())).modules().isEmpty());
            control(panel, JButton.class, "Select all").doClick(0);
            var box = control(panel, JCheckBox.class, "Use Python for module analysis");
            assertTrue(box.getText().contains("Moved venv"));
            box.doClick(0);
            var draft = (ProjectSetupApplier.PythonChoice) assertOneElement(dialog.selectedChoices());
            assertEquals(custom, draft.executable());
            assertSame(getModule(), assertOneElement(draft.modules()).module());
            control(panel, JCheckBox.class, "Configure Python").doClick(0);
            assertFalse(box.isEnabled());
            assertEmpty(dialog.selectedChoices());
            dialog.doCancelAction();
            assertNull(ModuleRootManager.getInstance(getModule()).getSdk());
            assertEquals("Moved venv", new ProjectAssessment.ModuleState(other, null).sdkName());
        } finally {
            if (!Disposer.isDisposed(dialog.getDisposable())) Disposer.dispose(dialog.getDisposable());
        }
    }

    private ProjectAssessment.Item python(Path root) throws Exception {
        Files.writeString(root.resolve("main.py"), "print(42)");
        return ProjectAssessment.read(getProject(), root, new SetupTools(Map.of(), root, true),
                false, () -> {}).items().stream().filter(i -> i.kind() == ProjectKind.PYTHON).findFirst().orElseThrow();
    }

    public void testBatchSetupSkipsExplicitAndInheritedJdks() throws Exception {
        var root = createTempDirectory().toPath();
        var table = ProjectJdkTable.getInstance();
        var jdk = table.createSdk("Mixed JDK", JavaSdk.getInstance());
        WriteAction.run(() -> {
            var edit = jdk.getSdkModificator();
            edit.setHomePath(System.getProperty("java.home"));
            edit.setVersionString("java version \"21\"");
            edit.commitChanges();
            table.addJdk(jdk, getTestRootDisposable());
            ProjectRootManager.getInstance(getProject()).setProjectSdk(jdk);
        });
        var explicit = createModule("java");
        var inherited = createModule("kotlin");
        ModuleRootModificationUtil.setModuleSdk(explicit, jdk);
        ModuleRootModificationUtil.updateModel(inherited, model -> model.inheritSdk());
        ModuleRootModificationUtil.setModuleSdk(getModule(), null);
        var item = python(root);
        assertEquals(List.of(getModule()), item.modules().stream().map(ProjectAssessment.ModuleState::module).toList());
        var state = new ProjectAssessment.ModuleState(explicit, jdk);
        try {
            ProjectSetupApplier.validate(getProject(), List.of(new ProjectSetupApplier.PythonChoice(
                    root.resolve("main.py"), List.of(state))));
            fail("A stale or forged batch must not replace a Java SDK");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("changed"));
        }
        assertSame(jdk, ModuleRootManager.getInstance(explicit).getSdk());
        assertTrue(ModuleRootManager.getInstance(inherited).isSdkInherited());
    }

    public void testMissingJdkIsNotAnEmptyPythonSlot() throws Exception {
        var root = createTempDirectory().toPath();
        ModuleRootModificationUtil.updateModel(getModule(), model -> model.setInvalidSdk("Unavailable", "JavaSDK"));
        var item = python(root);
        assertEmpty(item.modules());
        assertEquals(ProjectAssessment.State.INFO, item.state());
        ModuleRootModificationUtil.updateModel(getModule(), model -> model.setInvalidSdk("Moved venv", "Python SDK"));
        assertEquals(getModule(), assertOneElement(python(root).modules()).module());
    }

    public void testAChangedUnresolvedPythonReferenceInvalidatesAnOpenDraft() throws Exception {
        var root = createTempDirectory().toPath();
        ModuleRootModificationUtil.updateModel(getModule(), model -> model.setInvalidSdk("Original", "Python SDK"));
        var draft = new ProjectSetupApplier.PythonChoice(root.resolve("main.py"), python(root).modules());
        ModuleRootModificationUtil.updateModel(getModule(), model -> model.setInvalidSdk("Replacement", "Python SDK"));
        try {
            ProjectSetupApplier.validate(getProject(), List.of(draft));
            fail("Two unresolved Python SDK references can identify different environments");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("changed"));
        }
    }
}
