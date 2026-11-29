package org.openkaryon.karyoforge.biology.variant;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import javax.swing.*;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.List;

/** Independent multiline alternatives remain lossless while editing a preset draft. */
final class VariantPresetDialog extends DialogWrapper {
    private final VariantFilterPresets.Preset original;
    private final JTextField name;
    private final JTabbedPane alternatives = new JTabbedPane();
    private final List<JTextArea> expressions = new ArrayList<>();
    private final JPanel panel = new JPanel(new BorderLayout(4, 4));
    VariantPresetDialog(Project project, VariantFilterPresets.Preset original) {
        super(project);this.original = original;name = new JTextField(original.name());name.getAccessibleContext().setAccessibleName("Preset name");panel.add(name, BorderLayout.NORTH);
        for (String expression : original.expressions()) add(expression);panel.add(alternatives, BorderLayout.CENTER);
        var buttons = new JPanel(new FlowLayout(FlowLayout.LEADING));
        var add = new JButton("Add alternative");add.addActionListener(event -> {if (expressions.size() < VariantFilterPresets.MAX_ALTERNATIVES) add("");else setErrorText("At most 16 alternatives are supported.");});buttons.add(add);
        var remove = new JButton("Remove alternative");remove.addActionListener(event -> removeAlternative(alternatives.getSelectedIndex()));buttons.add(remove);panel.add(buttons, BorderLayout.SOUTH);setTitle("Edit Variant Preset");init();
    }
    private void add(String expression) {var text = new JTextArea(expression, 9, 48);text.getAccessibleContext().setAccessibleName("Preset alternative " + (expressions.size() + 1));expressions.add(text);alternatives.addTab("Alternative " + expressions.size(), new JScrollPane(text));alternatives.setSelectedIndex(expressions.size() - 1);}
    void removeAlternative(int index) {if (index < 0 || index >= expressions.size() || expressions.size() == 1) return;expressions.remove(index);alternatives.removeTabAt(index);for (int item = 0; item < expressions.size(); item++) alternatives.setTitleAt(item, "Alternative " + (item + 1));}
    VariantFilterPresets.Preset edited() throws VariantFilter.SyntaxError {
        var changed = new ArrayList<String>();for (var text : expressions) {String expression = text.getText();if (expression.isBlank()) throw new IllegalArgumentException("An alternative cannot be empty.");VariantFilter.parse(expression);changed.add(expression);}return new VariantFilterPresets.Preset(original.id(), name.getText(), changed);
    }
    @Override protected void doOKAction() {try {edited();super.doOKAction();}catch (VariantFilter.SyntaxError | IllegalArgumentException invalid) {setErrorText(invalid.getMessage());}}
    @Override protected JComponent createCenterPanel() {return panel;}
}
