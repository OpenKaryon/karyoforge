package org.openkaryon.karyoforge.usage;

import com.intellij.execution.RunManager;
import com.intellij.openapi.components.RoamingType;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.StoragePathMacros;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.util.JDOMUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jdom.Element;
import org.openkaryon.karyoforge.languages.packs.LanguagePack;
import org.openkaryon.karyoforge.setup.SetupPreferences;

import java.util.*;

public final class UsagePreferencesIntegrationTest extends BasePlatformTestCase {
    private Element appBefore, projectBefore;
    @Override public void setUp() throws Exception {
        super.setUp(); appBefore = ApplicationUsagePreferences.getInstance().getState();
        projectBefore = ProjectUsagePreferences.getInstance(getProject()).getState();
        ApplicationUsagePreferences.getInstance().loadState(new Element("usage").setAttribute("version", "1"));
        ProjectUsagePreferences.getInstance(getProject()).loadState(new Element("usage").setAttribute("version", "1"));
    }
    @Override protected void tearDown() throws Exception {
        try {
            ApplicationUsagePreferences.getInstance().loadState(appBefore);
            ProjectUsagePreferences.getInstance(getProject()).loadState(projectBefore);
        } finally { super.tearDown(); }
    }

    public void testNativeApplicationAndWorkspaceServicesResolveSeparateScopesAndRestoreDefaults() {
        var app = ApplicationUsagePreferences.getInstance(); var local = ProjectUsagePreferences.getInstance(getProject());
        app.finish(app.snapshot().revision(), UsageSelection.of(Set.of(UsageCatalog.Role.DEVELOPMENT),
                Set.of(UsageCatalog.Module.DATABASES), Set.of(), Map.of()));
        String applicationXml = JDOMUtil.writeElement(app.getState());
        local.applyOverride(local.snapshot().revision(), UsageSelection.of(Set.of(UsageCatalog.Role.SCIENCE_DATA),
                Set.of(UsageCatalog.Module.REMOTE_HPC), Set.of(UsageCatalog.Focus.R), Map.of()));
        var current = UsageCapabilities.request(getProject(), Set.of(), Set.of(), Set.of());
        var global = UsageCapabilities.request(null, Set.of(), Set.of(), Set.of());
        assertTrue(CapabilityResolver.resolve(current, UsageCatalog.Capability.REMOTE_HPC).visible());
        assertFalse(CapabilityResolver.resolve(current, UsageCatalog.Capability.DATABASES).visible());
        assertTrue(CapabilityResolver.resolve(global, UsageCatalog.Capability.DATABASES).visible());
        assertFalse(CapabilityResolver.resolve(global, UsageCatalog.Capability.REMOTE_HPC).visible());
        assertEquals(applicationXml, JDOMUtil.writeElement(app.getState()));
        local.useApplicationDefaults(local.snapshot().revision());
        assertTrue(CapabilityResolver.resolve(UsageCapabilities.request(getProject(), Set.of(), Set.of(), Set.of()),
                UsageCatalog.Capability.DATABASES).visible());
        assertEquals(RoamingType.DISABLED, ApplicationUsagePreferences.class.getAnnotation(State.class).storages()[0].roamingType());
        assertEquals(StoragePathMacros.WORKSPACE_FILE, ProjectUsagePreferences.class.getAnnotation(State.class).storages()[0].value());
    }

    public void testNativePersistenceRestoresSelectionAndDoesNotChangeSdkRunsOrExistingSetupPreference() throws Exception {
        var service = ApplicationUsagePreferences.getInstance(); var sdks = List.of(ProjectJdkTable.getInstance().getAllJdks());
        var manager = RunManager.getInstance(getProject()); var runs = List.copyOf(manager.getAllSettings());
        boolean offer = SetupPreferences.getInstance().offersOnOpen();
        var selected = UsageSelection.of(Set.of(UsageCatalog.Role.ML_AI), Set.of(), Set.of(), Map.of());
        service.finish(service.snapshot().revision(), selected);
        String saved = JDOMUtil.writeElement(service.getState()); service.loadState(JDOMUtil.load(saved));
        assertEquals(selected, service.snapshot().selection()); assertEquals(UsageSnapshot.Onboarding.COMPLETED, service.snapshot().onboarding());
        assertEquals(sdks, List.of(ProjectJdkTable.getInstance().getAllJdks())); assertEquals(runs, manager.getAllSettings());
        assertEquals(offer, SetupPreferences.getInstance().offersOnOpen());
    }

    public void testEveryExistingLanguagePackHasAStableFocusWithoutLoadingItsOptionalAdapter() {
        for (var pack : LanguagePack.values()) {
            var focus = Arrays.stream(UsageCatalog.Focus.values()).filter(f -> f.id().equals(pack.key())).findFirst().orElseThrow();
            assertEquals(UsageCatalog.Capability.LANGUAGE_SERVERS, focus.capability());
        }
    }
}
