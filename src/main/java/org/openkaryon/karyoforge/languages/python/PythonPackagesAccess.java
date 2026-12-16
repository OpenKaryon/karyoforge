package org.openkaryon.karyoforge.languages.python;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.openapi.wm.ex.ToolWindowManagerListener;
import com.intellij.ui.content.ContentFactory;
import com.intellij.ui.content.ContentManager;
import com.intellij.ui.content.ContentManagerEvent;
import com.intellij.ui.content.ContentManagerListener;
import org.jetbrains.annotations.NotNull;

/** Keep an empty, already visible Packages window usable while Python initializes. */
public final class PythonPackagesAccess implements ToolWindowManagerListener {
    @Override public void toolWindowShown(@NotNull ToolWindow window) {
        if ("Python Packages".equals(window.getId()) && !window.isDisposed()) fill(window.getContentManager());
    }

    @Override public void stateChanged(@NotNull ToolWindowManager manager) {
        var window = manager.getToolWindow("Python Packages");
        if (window != null && window.isVisible()) toolWindowShown(window);
    }

    static void fill(ContentManager manager) {
        if (manager.getContentCount() != 0) return;
        var actions = ActionManager.getInstance();
        var group = new DefaultActionGroup();
        for (String id : new String[]{"chooseInterpreter", "managePackages", "installRequirements"}) {
            group.add(actions.getAction("org.openkaryon.karyoforge.python." + id));
        }
        var toolbar = actions.createActionToolbar("KaryoForge.Packages", group, false);
        var panel = new javax.swing.JPanel(new java.awt.BorderLayout());
        toolbar.setTargetComponent(panel);
        panel.add(toolbar.getComponent(), java.awt.BorderLayout.NORTH);
        var entry = ContentFactory.getInstance().createContent(panel, "Packages", false);
        var listener = new ContentManagerListener() {
            @Override public void contentAdded(@NotNull ContentManagerEvent event) {
                if (event.getContent() != entry) manager.removeContent(entry, true);
            }
        };
        manager.addContentManagerListener(listener);
        com.intellij.openapi.util.Disposer.register(entry, () -> manager.removeContentManagerListener(listener));
        manager.addContent(entry);
    }
}
