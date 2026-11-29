package org.openkaryon.karyoforge.usage;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;

/** Three native screens backed by one immutable baseline; navigation never commits. */
public final class UsageWizard extends DialogWrapper {
    private final UsageDraft draft;
    final UsageChoices choices;
    final JBCheckBox inherit = UsageChoices.check("Use application defaults for this project", "Inherit application usage defaults");
    private final CardLayout cards = new CardLayout();
    private final JPanel pages = new JPanel(cards);
    final JTextArea preview = UsageChoices.text("");
    private final JLabel heading = new JLabel();
    private final Action back = new AbstractAction("Back") {
        @Override public void actionPerformed(ActionEvent event) { if (page > 0) { page--; showPage(); } }
    };
    private final Action skip = new AbstractAction("Skip") {
        @Override public void actionPerformed(ActionEvent event) { commit(UsageSelection.GENERAL, false); }
    };
    private int page;

    public UsageWizard(@Nullable Project project, boolean projectOnly) {
        super(project); setModal(false); draft = new UsageDraft(project, projectOnly ? UsageDraft.Scope.PROJECT : UsageDraft.Scope.APPLICATION);
        choices = new UsageChoices(draft.initial); inherit.setSelected(!draft.baseline.projectOverride());
        inherit.addActionListener(event -> choices.setEnabled(draft.baseline.readable() && !inherit.isSelected()));
        preview.getAccessibleContext().setAccessibleName("Usage selection preview");
        setTitle(projectOnly ? "Project Presets & Modules - KaryoForge" : "Presets & Modules - KaryoForge");
        init(); showPage();
    }

    @Override protected JComponent createCenterPanel() {
        pages.add(UsageChoices.scroll(choices.rolePanel), "0"); pages.add(UsageChoices.scroll(choices.detailPanel), "1");
        pages.add(UsageChoices.scroll(preview), "2");
        var header = new JPanel(new BorderLayout(0, 6)); header.add(heading, BorderLayout.NORTH);
        if (draft.scope == UsageDraft.Scope.PROJECT) header.add(inherit, BorderLayout.SOUTH);
        var panel = new JPanel(new BorderLayout(0, 10)); panel.add(header, BorderLayout.NORTH); panel.add(pages, BorderLayout.CENTER);
        panel.setPreferredSize(new Dimension(JBUI.scale(720), JBUI.scale(500)));
        choices.setEnabled(draft.baseline.readable() && (draft.scope != UsageDraft.Scope.PROJECT || !inherit.isSelected()));
        inherit.setEnabled(draft.baseline.readable()); return panel;
    }

    private void showPage() {
        heading.setText(new String[]{"1 of 3: Choose how you work", "2 of 3: Languages and optional modules", "3 of 3: Review your choices"}[page]);
        cards.show(pages, Integer.toString(page)); back.setEnabled(page > 0);
        setOKButtonText(page < 2 ? "Next" : "Finish"); setOKActionEnabled(page < 2 || draft.baseline.readable()); skip.setEnabled(draft.baseline.readable());
        if (page == 2) {
            var selected = draft.scope == UsageDraft.Scope.PROJECT && inherit.isSelected()
                    ? ApplicationUsagePreferences.getInstance().snapshot().selection() : choices.selection();
            preview.setText(UsageChoices.preview(selected)); preview.setCaretPosition(0);
        }
        if (!draft.baseline.readable()) setErrorText("These preferences use an unsupported schema version. They are preserved unchanged; this build cannot edit them.");
    }

    @Override protected void doOKAction() {
        if (page < 2) { page++; showPage(); return; }
        commit(choices.selection(), draft.scope == UsageDraft.Scope.PROJECT && inherit.isSelected());
    }
    private void commit(UsageSelection selected, boolean inheritDefaults) {
        try { draft.apply(selected, inheritDefaults); close(OK_EXIT_CODE); }
        catch (IllegalStateException | java.util.ConcurrentModificationException failure) {
            setErrorText(failure.getMessage() + " Close and reopen this setup to review the current preferences.");
        }
    }
    @Override public void doCancelAction() { draft.cancel(); super.doCancelAction(); }
    @Override protected Action @NotNull [] createActions() { return new Action[]{back, skip, getOKAction(), getCancelAction()}; }
}
