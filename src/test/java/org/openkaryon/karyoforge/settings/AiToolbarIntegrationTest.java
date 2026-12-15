package org.openkaryon.karyoforge.settings;

import com.intellij.ide.ui.customization.CustomActionsSchema;
import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.Anchor;
import com.intellij.openapi.actionSystem.Constraints;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.options.advanced.AdvancedSettings;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.util.ui.UIUtil;
import com.intellij.util.xmlb.XmlSerializer;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;
import org.jetbrains.annotations.NotNull;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** Exercises the real AI hub action and the platform's corrected toolbar cache. */
public final class AiToolbarIntegrationTest extends BasePlatformTestCase {
    private static final String AI_ACTION_ID = "AIAssistantHubPopupAction";
    private static final List<String> GROUP_IDS = List.of("MainToolbarRight", "NavBarToolBar");
    private EditorPreferences.Snapshot previousState;
    private int previousTemporaryLimit;
    private ActionManager manager;
    private AnAction aiAction;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        assertTrue("Toolbar integration checks must run on EDT",
                ApplicationManager.getApplication().isDispatchThread());
        previousState = EditorPreferences.getInstance().getState();
        previousTemporaryLimit = AdvancedSettings.getInt(RunPreferences.TEMPORARY_LIMIT_KEY);
        setHidden(false);
        manager = ActionManager.getInstance();
        aiAction = manager.getAction(AI_ACTION_ID);
        assertNotNull("Load bundled org.jetbrains.completion.full.line for this native test", aiAction);
        assertEquals("com.intellij.llmInstaller.ui.hub.AIHubPopupAction", aiAction.getClass().getName());
        for (String groupId : GROUP_IDS) {
            assertTrue("The stock AI placement must be restored before each test: " + groupId,
                    children(groupId).contains(aiAction));
        }
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            setHidden(false);
            AdvancedSettings.setInt(RunPreferences.TEMPORARY_LIMIT_KEY, previousTemporaryLimit);
            EditorPreferences.getInstance().loadState(previousState);
            AiToolbarDefaults.getInstance().apply();
            UIUtil.dispatchAllInvocationEvents();
        } finally {
            super.tearDown();
        }
    }

    public void testOnlyAiButtonsAreRemovedAndRepeatedApplyDoesNotReorderOthers() {
        List<List<AnAction>> expected = new ArrayList<>();
        for (String groupId : GROUP_IDS) {
            List<AnAction> remaining = new ArrayList<>(children(groupId));
            remaining.remove(aiAction);
            expected.add(remaining);
        }
        setHidden(true);
        for (int index = 0; index < GROUP_IDS.size(); index++) {
            assertEquals(expected.get(index), children(GROUP_IDS.get(index)));
        }
        AiToolbarDefaults.getInstance().apply();
        for (int index = 0; index < GROUP_IDS.size(); index++) {
            assertEquals("Other toolbar buttons must retain order", expected.get(index), children(GROUP_IDS.get(index)));
        }
        assertSame("The native AI action stays registered", aiAction, manager.getAction(AI_ACTION_ID));
    }

    public void testToggleRestoresNativeOrderAndUpdatesAlreadyCachedCorrectedToolbar() {
        List<List<AnAction>> original = GROUP_IDS.stream().map(this::children).toList();
        CustomActionsSchema schema = CustomActionsSchema.getInstance();
        AnAction cached = schema.getCorrectedAction("MainToolbarNewUI");
        assertNotNull(cached);
        assertTrue("Warm the native corrected toolbar with its real AI button", containsAction(cached, aiAction));
        setHidden(true);
        assertFalse("The corrected group must discard its cached AI child", containsAction(cached, aiAction));
        assertFalse(containsAction(schema.getCorrectedAction("MainToolbarNewUI"), aiAction));
        setHidden(false);
        for (int index = 0; index < GROUP_IDS.size(); index++) {
            assertEquals("Restore the stock placement without moving other actions", original.get(index), children(GROUP_IDS.get(index)));
        }
        assertTrue(containsAction(schema.getCorrectedAction("MainToolbarNewUI"), aiAction));
        AiToolbarDefaults.getInstance().apply();
        for (int index = 0; index < GROUP_IDS.size(); index++) {
            assertEquals("Restoration must be idempotent", original.get(index), children(GROUP_IDS.get(index)));
        }
    }

    public void testUserToolbarChangesAndExplicitAiReinsertionArePreserved() {
        String groupId = "MainToolbarRight";
        DefaultActionGroup group = group(groupId);
        Constraints originalAiPlacement = (Constraints) group.getConstraints(aiAction).clone();
        String probeId = "KaryoForge.Test.ToolbarPreservationProbe";
        AnAction probe = new DumbAwareAction("Toolbar preservation probe") {
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {}
        };
        manager.registerAction(probeId, probe);
        try {
            setHidden(true);
            group.addAction(probe, new Constraints(Anchor.BEFORE, "SearchEverywhere"));
            group.addAction(aiAction, new Constraints(Anchor.FIRST, null));
            List<AnAction> manuallyEdited = children(groupId);
            AiToolbarDefaults.getInstance().apply();
            assertEquals("Repeated startup must respect a later explicit placement edit", manuallyEdited, children(groupId));
            setHidden(false);
            assertEquals("Toggle-off must not overwrite a manual AI placement", manuallyEdited, children(groupId));
            assertSame(Anchor.FIRST, group.getConstraints(aiAction).myAnchor);
            assertEquals(1L, children(groupId).stream().filter(action -> action == aiAction).count());
        } finally {
            setHidden(false);
            group.remove(probe);
            manager.unregisterAction(probeId);
            group.remove(aiAction);
            group.addAction(aiAction, originalAiPlacement);
            CustomActionsSchema.getInstance().invalidateCustomizedActionGroup("MainToolbarNewUI");
            CustomActionsSchema.getInstance().setCustomizationSchemaForCurrentProjects();
        }
    }

    public void testAButtonRemovedBeforeOurApplyIsNotInventedOnDisable() {
        DefaultActionGroup group = group("MainToolbarRight");
        Constraints original = (Constraints) group.getConstraints(aiAction).clone();
        group.remove(aiAction);
        try {
            setHidden(true);
            setHidden(false);
            assertFalse("Restore only placements actually removed by KaryoForge", children("MainToolbarRight").contains(aiAction));
            assertTrue(children("NavBarToolBar").contains(aiAction));
        } finally {
            group.addAction(aiAction, original);
            CustomActionsSchema.getInstance().invalidateCustomizedActionGroup("MainToolbarNewUI");
            CustomActionsSchema.getInstance().setCustomizationSchemaForCurrentProjects();
        }
    }

    public void testBackgroundApplyAndServiceUnloadUseEdtAndRestoreOwnPlacements() {
        List<List<AnAction>> original = GROUP_IDS.stream().map(this::children).toList();
        AiToolbarDefaults temporaryService = new AiToolbarDefaults();
        EditorPreferences.getInstance().setHideJetBrainsAiToolbarEnabled(true);
        try {
            CompletableFuture.runAsync(temporaryService::apply).join();
            UIUtil.dispatchAllInvocationEvents();
            for (String groupId : GROUP_IDS) assertFalse(children(groupId).contains(aiAction));
            CompletableFuture.runAsync(temporaryService::dispose).join();
            UIUtil.dispatchAllInvocationEvents();
            for (int index = 0; index < GROUP_IDS.size(); index++) {
                assertEquals("Plugin unload restores its own removed placements", original.get(index), children(GROUP_IDS.get(index)));
            }
            temporaryService.apply();
            for (String groupId : GROUP_IDS) assertTrue("A disposed service must stay inactive", children(groupId).contains(aiAction));
        } finally {
            temporaryService.dispose();
            UIUtil.dispatchAllInvocationEvents();
            EditorPreferences.getInstance().setHideJetBrainsAiToolbarEnabled(false);
        }
    }

    public void testPostStartupInAnAlreadyOpenProjectAppliesAndReversesToolbarDefault() {
        assertTrue("Use the existing fixture project without firing projectOpened again", getProject().isOpen());
        List<List<AnAction>> original = GROUP_IDS.stream().map(this::children).toList();
        EditorPreferences.getInstance().setHideJetBrainsAiToolbarEnabled(true);
        runPostStartupOnBackgroundThread();
        for (int index = 0; index < GROUP_IDS.size(); index++) {
            List<AnAction> expected = new ArrayList<>(original.get(index));
            expected.remove(aiAction);
            assertEquals("Dynamic enable must remove only the AI promotion action", expected, children(GROUP_IDS.get(index)));
        }
        List<List<AnAction>> hidden = GROUP_IDS.stream().map(this::children).toList();
        runPostStartupOnBackgroundThread();
        for (int index = 0; index < GROUP_IDS.size(); index++) {
            assertEquals("Repeated post-startup must be idempotent", hidden.get(index), children(GROUP_IDS.get(index)));
        }
        EditorPreferences.getInstance().setHideJetBrainsAiToolbarEnabled(false);
        runPostStartupOnBackgroundThread();
        for (int index = 0; index < GROUP_IDS.size(); index++) {
            assertEquals("Post-startup respects an opt-out and restores the original order", original.get(index), children(GROUP_IDS.get(index)));
        }
    }

    private void runPostStartupOnBackgroundThread() {
        Continuation<Unit> continuation = new Continuation<>() {
            @Override
            public @NotNull CoroutineContext getContext() {
                return EmptyCoroutineContext.INSTANCE;
            }

            @Override
            public void resumeWith(@NotNull Object result) {
                throw new AssertionError("The synchronous startup activity must return Unit directly");
            }
        };
        var startup = CompletableFuture.supplyAsync(() -> new RunDefaultsStartup().execute(getProject(), continuation));
        Object result = PlatformTestUtil.waitForFuture(startup, 30_000);
        assertSame(Unit.INSTANCE, result);
        UIUtil.dispatchAllInvocationEvents();
    }

    public void testSettingsDefaultApplyResetAndPersistedOptOut() {
        EditorPreferences settings = EditorPreferences.getInstance();
        settings.loadState(new EditorPreferences.Snapshot());
        assertTrue("Fresh settings hide the paid AI promotion button", settings.isHideJetBrainsAiToolbarEnabled());
        EditingSettingsConfigurable configurable = new EditingSettingsConfigurable();
        try {
            JBCheckBox checkbox = findAiCheckbox(configurable.createComponent());
            assertNotNull(checkbox);
            assertTrue(checkbox.isSelected());
            checkbox.setSelected(false);
            assertTrue(configurable.isModified());
            configurable.apply();
            assertFalse(settings.isHideJetBrainsAiToolbarEnabled());
            assertFalse(configurable.isModified());
            var xml = XmlSerializer.serialize(settings.getState());
            settings.loadState(new EditorPreferences.Snapshot());
            settings.loadState(XmlSerializer.deserialize(xml, EditorPreferences.Snapshot.class));
            assertFalse("The opt-out survives native XML state reload", settings.isHideJetBrainsAiToolbarEnabled());
            checkbox.setSelected(true);
            configurable.reset();
            assertFalse("Reset discards the unapplied toolbar change", checkbox.isSelected());
        } finally {
            configurable.disposeUIResources();
        }
    }

    private void setHidden(boolean hidden) {
        EditorPreferences.getInstance().setHideJetBrainsAiToolbarEnabled(hidden);
        AiToolbarDefaults.getInstance().apply();
    }

    private DefaultActionGroup group(String id) {
        AnAction action = manager.getAction(id);
        assertInstanceOf(action, DefaultActionGroup.class);
        return (DefaultActionGroup) action;
    }

    private List<AnAction> children(String id) {
        return List.of(group(id).getChildren(manager));
    }

    private static boolean containsAction(AnAction root, AnAction candidate) {
        Set<AnAction> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        return containsAction(root, candidate, visited);
    }

    private static boolean containsAction(AnAction action, AnAction candidate, Set<AnAction> visited) {
        if (action == candidate) return true;
        if (action == null || !visited.add(action) || !(action instanceof ActionGroup group)) return false;
        for (AnAction child : group.getChildren((AnActionEvent) null)) {
            if (containsAction(child, candidate, visited)) return true;
        }
        return false;
    }

    private static JBCheckBox findAiCheckbox(Container container) {
        for (Component child : container.getComponents()) {
            if (child instanceof JBCheckBox checkbox && checkbox.getText().contains("JetBrains AI")) return checkbox;
            if (child instanceof Container nested) {
                JBCheckBox found = findAiCheckbox(nested);
                if (found != null) return found;
            }
        }
        return null;
    }
}
