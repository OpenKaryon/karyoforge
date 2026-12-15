package org.openkaryon.karyoforge.settings;

import com.intellij.ide.ui.customization.CustomActionsSchema;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.Anchor;
import com.intellij.openapi.actionSystem.Constraints;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.components.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/** Removes the bundled AI promotion button without disabling local completion or AI plugins. */
@Service(Service.Level.APP)
public final class AiToolbarDefaults implements Disposable {
    private static final String AI_ACTION_ID = "AIAssistantHubPopupAction";
    private static final String[] GROUP_IDS = {"MainToolbarRight", "NavBarToolBar"};
    // Keep IDs and independent constraints only: plugin actions can unload while this service lives.
    private final Map<String, Constraints> removedPlacements = new LinkedHashMap<>();
    private volatile boolean disposed;

    public static AiToolbarDefaults getInstance() {
        return ApplicationManager.getApplication().getService(AiToolbarDefaults.class);
    }

    public void apply() {
        Application application = ApplicationManager.getApplication();
        if (disposed || application.isDisposed()) return;
        Runnable update = () -> {
            if (disposed || application.isDisposed()) return;
            application.assertIsDispatchThread();
            boolean changed = EditorPreferences.getInstance().isHideJetBrainsAiToolbarEnabled()
                    ? removeButtons() : restoreButtons();
            if (changed) refreshToolbars();
        };
        if (application.isDispatchThread()) update.run();
        else application.invokeLater(update, ModalityState.any());
    }

    private boolean removeButtons() {
        ActionManager manager = ActionManager.getInstance();
        AnAction action = manager.getAction(AI_ACTION_ID);
        if (action == null) return false;
        boolean changed = false;
        for (String groupId : GROUP_IDS) {
            // Do not overwrite an explicit later edit to a placement we already removed.
            if (removedPlacements.containsKey(groupId)) continue;
            if (!(manager.getAction(groupId) instanceof DefaultActionGroup group)) continue;
            AnAction[] children = group.getChildren(manager);
            int index = indexOf(children, action);
            if (index < 0) continue;
            Constraints original = group.getConstraints(action);
            Constraints placement = original != null ? (Constraints) original.clone()
                    : placementFromNeighbours(manager, children, index);
            group.remove(action);
            removedPlacements.put(groupId, placement);
            changed = true;
        }
        return changed;
    }

    private boolean restoreButtons() {
        if (removedPlacements.isEmpty()) return false;
        ActionManager manager = ActionManager.getInstance();
        AnAction action = manager.getAction(AI_ACTION_ID);
        boolean changed = false;
        if (action != null) {
            for (Map.Entry<String, Constraints> entry : removedPlacements.entrySet()) {
                if (!(manager.getAction(entry.getKey()) instanceof DefaultActionGroup group)) continue;
                if (indexOf(group.getChildren(manager), action) >= 0) continue;
                group.addAction(action, (Constraints) entry.getValue().clone());
                changed = true;
            }
        }
        removedPlacements.clear();
        return changed;
    }

    private static int indexOf(AnAction[] actions, AnAction candidate) {
        for (int index = 0; index < actions.length; index++) {
            if (actions[index] == candidate) return index;
        }
        return -1;
    }

    private static Constraints placementFromNeighbours(ActionManager manager, AnAction[] children, int index) {
        for (int next = index + 1; next < children.length; next++) {
            String nextId = manager.getId(children[next]);
            if (nextId != null) return new Constraints(Anchor.BEFORE, nextId);
        }
        for (int previous = index - 1; previous >= 0; previous--) {
            String previousId = manager.getId(children[previous]);
            if (previousId != null) return new Constraints(Anchor.AFTER, previousId);
        }
        return (Constraints) Constraints.LAST.clone();
    }

    private static void refreshToolbars() {
        CustomActionsSchema schema = CustomActionsSchema.getInstance();
        schema.invalidateCustomizedActionGroup("MainToolbarNewUI");
        schema.invalidateCustomizedActionGroup("MainToolbarRight");
        schema.invalidateCustomizedActionGroup("NavBarToolBar");
        schema.setCustomizationSchemaForCurrentProjects();
    }

    @Override
    public void dispose() {
        disposed = true;
        Application application = ApplicationManager.getApplication();
        // isDisposed also covers disposal in progress in the pinned platform container.
        if (application.isDisposed()) return;
        Runnable restore = () -> {
            if (application.isDisposed()) return;
            application.assertIsDispatchThread();
            if (restoreButtons()) refreshToolbars();
        };
        if (application.isDispatchThread()) restore.run();
        else application.invokeLater(restore, ModalityState.any());
    }
}
