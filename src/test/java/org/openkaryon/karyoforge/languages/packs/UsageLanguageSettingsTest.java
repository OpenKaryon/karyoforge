package org.openkaryon.karyoforge.languages.packs;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.openkaryon.karyoforge.usage.ApplicationUsagePreferences;
import org.openkaryon.karyoforge.usage.UsageSelection;

import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class UsageLanguageSettingsTest extends BasePlatformTestCase {
    public void testFilteredNativeSettingsPreserveUnselectedAdvancedProfilesAndExplicitSetupKeepsFullAccess() throws Exception {
        var usage=ApplicationUsagePreferences.getInstance(); var oldUsage=usage.getState();
        var profiles=LanguagePackSettings.getInstance(); var oldProfiles=profiles.getState();
        var page=new LanguagePacksConfigurable(true);
        try {
            usage.finish(usage.snapshot().revision(), UsageSelection.GENERAL);
            assertFalse(new UsageLanguageSettingsProviders.Packs().canCreateConfigurable());
            assertFalse(new UsageLanguageSettingsProviders.Nextflow().canCreateConfigurable());
            usage.finish(usage.snapshot().revision(), new UsageSelection(Set.of("development"),Set.of(),Set.of("go"),Map.of()));
            assertTrue(new UsageLanguageSettingsProviders.Packs().canCreateConfigurable());
            var go=profiles.profile(LanguagePack.GO); go.enabled=false; profiles.setProfile(LanguagePack.GO,go);
            var rust=profiles.profile(LanguagePack.RUST); rust.enabled=false; rust.executable="retained-rust";
            rust.arguments=List.of("--retained"); rust.initializationOptions="{\"owned\":true}"; profiles.setProfile(LanguagePack.RUST,rust);
            // Capture the application choices at page construction, as the conditional provider does.
            page.disposeUIResources(); page=new LanguagePacksConfigurable(true); var component=page.createComponent();
            var selector=find(component,JComboBox.class,null); assertEquals(1,selector.getItemCount()); assertEquals(LanguagePack.GO,selector.getSelectedItem());
            var executable=find(component,JTextField.class,"Language server executable"); executable.setText("owned-gopls");
            page.apply(); assertEquals(rust, profiles.profile(LanguagePack.RUST));
            assertFalse(new UsageLanguageSettingsProviders.Nextflow().canCreateConfigurable());
            var explicit=new LanguagePacksConfigurable();
            try { assertEquals(LanguagePack.values().length,find(explicit.createComponent(),JComboBox.class,null).getItemCount()); }
            finally { explicit.disposeUIResources(); }
        } finally { page.disposeUIResources(); profiles.loadState(oldProfiles); usage.loadState(oldUsage); }
    }
    public void testBioinformaticsOffersOnlyWorkflowPacksAndDoesNotImplyRSetup() {
        var usage=ApplicationUsagePreferences.getInstance(); var previous=usage.getState();
        try {
            usage.finish(usage.snapshot().revision(),new UsageSelection(Set.of("science-data"),Set.of("bioinformatics"),Set.of(),Map.of()));
            assertTrue(new UsageLanguageSettingsProviders.Packs().canCreateConfigurable());
            assertTrue(new UsageLanguageSettingsProviders.Nextflow().canCreateConfigurable());
            var page=new LanguagePacksConfigurable(true);
            try { var selector=find(page.createComponent(),JComboBox.class,null); assertEquals(2,selector.getItemCount()); assertEquals(LanguagePack.WDL,selector.getItemAt(0)); assertEquals(LanguagePack.CWL,selector.getItemAt(1)); }
            finally { page.disposeUIResources(); }
        } finally { usage.loadState(previous); }
    }
    private static <T extends Component> T find(Component root,Class<T> type,String name) {
        if(type.isInstance(root) && (name==null || name.equals(root.getAccessibleContext().getAccessibleName()))) return type.cast(root);
        if(root instanceof Container container) for(var child:container.getComponents()) { var found=find(child,type,name); if(found!=null)return found; }
        return null;
    }
}
