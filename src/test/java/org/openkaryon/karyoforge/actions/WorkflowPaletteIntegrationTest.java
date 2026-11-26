package org.openkaryon.karyoforge.actions;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionPlaces;
import com.intellij.openapi.actionSystem.ActionUiKind;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.ui.popup.ListPopupStep;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.popup.list.ListPopupImpl;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

public final class WorkflowPaletteIntegrationTest extends BasePlatformTestCase {
    private static final String PALETTE_ID = "org.openkaryon.karyoforge.workflowPalette";

    public void testToolsMenuRegistersThePaletteOutsideItsOwnSourceGroup() {
        var actions = ActionManager.getInstance();
        var palette = palette();
        var tools = (DefaultActionGroup) actions.getAction(WorkflowPaletteAction.TOOLS_GROUP_ID);
        assertNotNull(tools);
        assertFalse(Arrays.asList(tools.getChildren(actions)).contains(palette));
        var menu = (DefaultActionGroup) actions.getAction("ToolsMenu");
        assertTrue(Arrays.asList(menu.getChildren(actions)).contains(palette));
        var noProject = event(palette, DataContext.EMPTY_CONTEXT);
        palette.update(noProject);
        assertFalse(noProject.getPresentation().isEnabledAndVisible());
        assertNull(WorkflowPaletteAction.createPopup(noProject));
        var activeProject = event(palette, context(null));
        palette.update(activeProject);
        assertTrue(activeProject.getPresentation().isEnabledAndVisible());
    }

    public void testPopupSearchesSharedActionsAndPassesTheActiveFileToTheSelection() {
        var actions = ActionManager.getInstance();
        var tools = (DefaultActionGroup) actions.getAction(WorkflowPaletteAction.TOOLS_GROUP_ID);
        var file = myFixture.addFileToProject("workflow.txt", "fixture").getVirtualFile();
        var selected = new AtomicReference<VirtualFile>();
        var fileAction = new DumbAwareAction("Fixture File Action") {
            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.BGT;
            }

            @Override
            public void update(@NotNull AnActionEvent event) {
                event.getPresentation().setEnabled(CommonDataKeys.VIRTUAL_FILE.getData(event.getDataContext()) != null);
            }

            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                selected.set(CommonDataKeys.VIRTUAL_FILE.getData(event.getDataContext()));
            }
        };
        tools.add(fileAction);
        try {
            var noFile = WorkflowPaletteAction.createPopup(event(palette(), context(null)));
            assertNotNull(noFile);
            try {
                ListPopupStep<?> step = noFile.getListStep();
                assertFalse(labels(step).contains("Fixture File Action"));
            } finally {
                Disposer.dispose(noFile);
            }

            var popup = WorkflowPaletteAction.createPopup(event(palette(), context(file)));
            assertNotNull(popup);
            try {
                ListPopupStep<?> step = popup.getListStep();
                assertTrue(step.isSpeedSearchEnabled());
                var labels = labels(step);
                assertTrue(labels.toString(), labels.stream().anyMatch(label -> label.startsWith("New Jupyter Notebook")));
                assertTrue(labels.toString(), labels.stream().anyMatch(label -> label.startsWith("Open Pipeline DAG")));
                assertFalse(labels.toString(), labels.stream().anyMatch(label -> label.contains("Workflow Palette")));
                var nativePopup = (ListPopupImpl) popup;
                var search = nativePopup.getSpeedSearch();
                search.type("Jupyter Notebook");
                assertTrue(search.shouldBeShowing("New Jupyter Notebook..."));
                assertFalse(search.shouldBeShowing("Open Pipeline DAG..."));
                choose(step, "Fixture File Action");
                assertSame(file, selected.get());
            } finally {
                Disposer.dispose(popup);
            }
        } finally {
            tools.remove(fileAction);
        }
    }

    private static WorkflowPaletteAction palette() {
        var action = ActionManager.getInstance().getAction(PALETTE_ID);
        assertInstanceOf(action, WorkflowPaletteAction.class);
        return (WorkflowPaletteAction) action;
    }

    private DataContext context(VirtualFile file) {
        return SimpleDataContext.builder().add(CommonDataKeys.PROJECT, getProject())
                .add(CommonDataKeys.VIRTUAL_FILE, file).build();
    }

    private static AnActionEvent event(WorkflowPaletteAction action, DataContext context) {
        return AnActionEvent.createEvent(context, action.getTemplatePresentation().clone(), ActionPlaces.MAIN_MENU,
                ActionUiKind.MAIN_MENU, null);
    }

    private static <T> List<String> labels(ListPopupStep<T> step) {
        return step.getValues().stream().map(step::getTextFor).toList();
    }

    private static <T> void choose(ListPopupStep<T> step, String label) {
        var action = step.getValues().stream().filter(item -> label.equals(step.getTextFor(item))).findFirst().orElseThrow();
        assertTrue(step.isSelectable(action));
        assertEquals(label, step.getSpeedSearchFilter().getIndexedString(action));
        step.onChosen(action, true);
        var execute = step.getFinalRunnable();
        assertNotNull(execute);
        execute.run();
    }
}
