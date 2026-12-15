package org.openkaryon.karyoforge.notebook.editor;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CustomShortcutSet;
import com.intellij.openapi.project.DumbAwareAction;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import java.util.function.BooleanSupplier;

/** Local to one code editor. Text, Markdown, prompts and other editors keep their keymaps. */
final class NotebookRunCellAction extends DumbAwareAction {
    private final BooleanSupplier enabled;
    private final Runnable run;

    NotebookRunCellAction(JComponent source, Disposable lifetime, BooleanSupplier enabled, Runnable run) {
        super("Run Notebook Cell");
        this.enabled = enabled;
        this.run = run;
        registerCustomShortcutSet(new CustomShortcutSet(KeyStroke.getKeyStroke("shift ENTER")), source, lifetime);
    }

    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.EDT; }

    @Override public void update(@NotNull AnActionEvent event) {
        event.getPresentation().setEnabled(enabled.getAsBoolean());
    }

    @Override public void actionPerformed(@NotNull AnActionEvent event) {
        if (enabled.getAsBoolean()) run.run();
    }
}
