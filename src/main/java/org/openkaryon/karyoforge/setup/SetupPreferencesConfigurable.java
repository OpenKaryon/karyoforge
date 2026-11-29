package org.openkaryon.karyoforge.setup;

import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.util.ui.FormBuilder;
import org.jetbrains.annotations.NotNull;
import javax.swing.JComponent;

public final class SetupPreferencesConfigurable implements SearchableConfigurable {
    private JBCheckBox offer;
    @Override public @NotNull String getId() { return "org.openkaryon.karyoforge.settings.projectSetup"; }
    @Override public String getDisplayName() { return "Project Setup"; }
    @Override public JComponent createComponent() {
        offer = new JBCheckBox("Offer project setup when opening projects"); reset();
        return FormBuilder.createFormBuilder().addComponent(offer)
                .addTooltip("Only file names and existing settings are inspected on open. Tools are configured only after Apply Selected.").getPanel();
    }
    @Override public boolean isModified() { return offer != null && offer.isSelected() != SetupPreferences.getInstance().offersOnOpen(); }
    @Override public void apply() { if (offer != null) SetupPreferences.getInstance().setOfferOnOpen(offer.isSelected()); }
    @Override public void reset() { if (offer != null) offer.setSelected(SetupPreferences.getInstance().offersOnOpen()); }
    @Override public void disposeUIResources() { offer = null; }
}
