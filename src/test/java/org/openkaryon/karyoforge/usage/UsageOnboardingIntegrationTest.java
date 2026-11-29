package org.openkaryon.karyoforge.usage;

import com.intellij.execution.RunManager;
import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.JDOMUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jdom.Element;
import org.openkaryon.karyoforge.setup.ProjectKind;

import java.awt.event.ActionEvent;
import java.util.*;

public final class UsageOnboardingIntegrationTest extends BasePlatformTestCase {
    private Element applicationBefore, projectBefore;
    private ApplicationUsagePreferences app;
    @Override public void setUp() throws Exception {
        super.setUp(); app = ApplicationUsagePreferences.getInstance(); applicationBefore = app.getState();
        var local = ProjectUsagePreferences.getInstance(getProject()); projectBefore = local.getState();
        app.loadState(new Element("usage").setAttribute("version", "1"));
        local.loadState(new Element("usage").setAttribute("version", "1"));
    }
    @Override protected void tearDown() throws Exception {
        try { app.loadState(applicationBefore); ProjectUsagePreferences.getInstance(getProject()).loadState(projectBefore); }
        finally { super.tearDown(); }
    }
    private void dispose(UsageWizard wizard) { if (!Disposer.isDisposed(wizard.getDisposable())) Disposer.dispose(wizard.getDisposable()); }
    private UsageSelection selected(String role, String module, String language) {
        return new UsageSelection(Set.of(role), module.isEmpty() ? Set.of() : Set.of(module), language.isEmpty() ? Set.of() : Set.of(language), Map.of());
    }
    private String xml() { return JDOMUtil.writeElement(app.getState()); }

    public void testThreeScreensAndBackKeepOneDraftUntilFinishAndPreserveUnknownChoices() throws Exception {
        app.loadState(JDOMUtil.load("<usage version='1'><modules><id value='future-module'/></modules><future value='retain'/></usage>"));
        var before = xml(); var wizard = new UsageWizard(getProject(), false);
        try {
            assertFalse(wizard.isModal());
            wizard.choices.roles.get(UsageCatalog.Role.EVERYDAY).setSelected(false);
            wizard.choices.roles.get(UsageCatalog.Role.DEVELOPMENT).setSelected(true);
            wizard.choices.roles.get(UsageCatalog.Role.SCIENCE_DATA).setSelected(true);
            wizard.doOKAction(); wizard.choices.languages.get(UsageCatalog.Focus.PYTHON).setSelected(true);
            wizard.choices.modules.get(UsageCatalog.Module.DATABASES).setSelected(true); wizard.doOKAction();
            assertTrue(wizard.preview.getText().contains("Python setup")); assertTrue(wizard.preview.getText().contains("Databases"));
            assertEquals(before, xml()); wizard.createActions()[0].actionPerformed(new ActionEvent(wizard, 0, "Back"));
            assertTrue(wizard.choices.languages.get(UsageCatalog.Focus.PYTHON).isSelected()); assertEquals(before, xml());
            wizard.doOKAction(); wizard.doOKAction();
            assertEquals(Set.of("development", "science-data"), app.snapshot().selection().roles());
            assertEquals(Set.of("databases", "future-module"), app.snapshot().selection().modules());
            assertEquals(Set.of("python"), app.snapshot().selection().languages());
            assertEquals("retain", app.getState().getChild("future").getAttributeValue("value"));
            assertEquals(UsageSnapshot.Onboarding.COMPLETED, app.snapshot().onboarding());
        } finally { dispose(wizard); }
    }

    public void testCancelDiscardsChoicesAndDismissesOnlyPendingAutomaticOnboarding() {
        var wizard = new UsageWizard(getProject(), false);
        try {
            wizard.choices.modules.get(UsageCatalog.Module.BIOINFORMATICS).setSelected(true); wizard.doOKAction(); wizard.doCancelAction();
            assertEquals(UsageSelection.GENERAL, app.snapshot().selection()); assertFalse(UsageOnboarding.pending());
            assertEquals(UsageSnapshot.Onboarding.DISMISSED, app.snapshot().onboarding());
        } finally { dispose(wizard); }
        app.finish(app.snapshot().revision(), selected("development", "databases", "go"));
        var completed = xml(); var reopened = new UsageWizard(getProject(), false);
        try { reopened.choices.languages.get(UsageCatalog.Focus.R).setSelected(true); reopened.doCancelAction(); assertEquals(completed, xml()); }
        finally { dispose(reopened); }
    }

    public void testSkipPersistsCommonCoreWithoutAssigningSdkOrCreatingRuns() {
        var sdks = List.of(ProjectJdkTable.getInstance().getAllJdks()); var runs = List.copyOf(RunManager.getInstance(getProject()).getAllSettings());
        var wizard = new UsageWizard(getProject(), false);
        try {
            wizard.choices.languages.get(UsageCatalog.Focus.R).setSelected(true);
            wizard.createActions()[1].actionPerformed(new ActionEvent(wizard, 0, "Skip"));
            assertEquals(UsageSelection.GENERAL, app.snapshot().selection()); assertFalse(UsageOnboarding.pending());
            assertEquals(sdks, List.of(ProjectJdkTable.getInstance().getAllJdks())); assertEquals(runs, RunManager.getInstance(getProject()).getAllSettings());
        } finally { dispose(wizard); }
    }

    public void testApplicationSettingsApplyAndResetUseTheCapturedRevisionAndNoProjectFocus() throws Exception {
        var page = new UsageConfigurable(); page.createComponent();
        try {
            assertFalse(page.isModified()); page.choices.languages.get(UsageCatalog.Focus.GO).setSelected(true); assertTrue(page.isModified());
            page.reset(); assertFalse(page.isModified()); assertFalse(page.choices.languages.get(UsageCatalog.Focus.GO).isSelected());
            page.choices.roles.get(UsageCatalog.Role.DEVELOPMENT).setSelected(true);
            app.finish(app.snapshot().revision(), selected("ml-ai", "", "python"));
            assertThrows(ConfigurationException.class, page::apply); assertEquals(Set.of("ml-ai"), app.snapshot().selection().roles());
            page.reset(); page.choices.modules.get(UsageCatalog.Module.CONTAINERS).setSelected(true); page.apply();
            assertTrue(app.snapshot().selection().modules().contains("containers")); assertFalse(page.isModified());
        } finally { page.disposeUIResources(); }
    }

    public void testProjectSettingsOverrideAndResetLeaveApplicationDefaultsUnchanged() throws Exception {
        app.finish(app.snapshot().revision(), selected("development", "databases", "go")); String global = xml();
        var page = new UsageConfigurable.Local(getProject()); page.createComponent();
        try {
            assertTrue(page.inherit.isSelected()); assertFalse(page.isModified()); page.inherit.doClick();
            page.choices.modules.get(UsageCatalog.Module.DATABASES).setSelected(false);
            page.choices.modules.get(UsageCatalog.Module.REMOTE_HPC).setSelected(true); page.apply();
            var local = ProjectUsagePreferences.getInstance(getProject()).snapshot();
            assertTrue(local.projectOverride()); assertEquals(Set.of("remote-hpc"), local.selection().modules()); assertEquals(global, xml());
            page.inherit.doClick(); page.apply(); assertFalse(ProjectUsagePreferences.getInstance(getProject()).snapshot().projectOverride()); assertEquals(global, xml());
        } finally { page.disposeUIResources(); }
    }

    public void testProjectDraftBasedOnInheritedDefaultsRejectsChangedApplicationChoices() {
        var draft = new UsageDraft(getProject(), UsageDraft.Scope.PROJECT);
        app.finish(app.snapshot().revision(), selected("science-data", "bioinformatics", "r"));
        assertThrows(ConcurrentModificationException.class, () -> draft.apply(draft.initial, false));
        assertFalse(ProjectUsagePreferences.getInstance(getProject()).snapshot().projectOverride());
        draft.cancel(); assertEquals(UsageSnapshot.Onboarding.COMPLETED, app.snapshot().onboarding());
    }

    public void testCancellingAProjectWizardDoesNotDismissApplicationOnboarding() {
        var wizard = new UsageWizard(getProject(), true);
        try {
            wizard.inherit.doClick(); wizard.choices.languages.get(UsageCatalog.Focus.R).setSelected(true); wizard.doCancelAction();
            assertTrue(UsageOnboarding.pending()); assertFalse(ProjectUsagePreferences.getInstance(getProject()).snapshot().projectOverride());
        } finally { dispose(wizard); }
    }

    public void testUnsupportedSchemaMakesBothUiEntryPointsReadOnlyAndCancellationRetainsIt() throws Exception {
        app.loadState(JDOMUtil.load("<usage version='42' marker='retain'><future value='keep'/></usage>")); String before = xml();
        var wizard = new UsageWizard(getProject(), false);
        try {
            assertFalse(wizard.choices.roles.get(UsageCatalog.Role.DEVELOPMENT).isEnabled());
            assertFalse(wizard.createActions()[1].isEnabled()); wizard.doOKAction(); wizard.doOKAction();
            wizard.doOKAction(); assertEquals(before, xml()); wizard.doCancelAction(); assertEquals(before, xml());
        } finally { dispose(wizard); }
        var page = new UsageConfigurable(); page.createComponent();
        try { assertFalse(page.isModified()); assertFalse(page.choices.languages.get(UsageCatalog.Focus.R).isEnabled()); page.apply(); assertEquals(before, xml()); }
        finally { page.disposeUIResources(); }
    }

    public void testOnlyChosenTechnologiesReceivePassiveSetupRecommendations() {
        assertFalse(UsageRecommendations.projectOffersEnabled(getProject()));
        app.finish(app.snapshot().revision(), new UsageSelection(Set.of("development"), Set.of(), Set.of("python", "go"), Map.of()));
        for (var kind : ProjectKind.values()) assertEquals(kind.name(), kind == ProjectKind.PYTHON || kind == ProjectKind.GO, UsageRecommendations.recommends(getProject(), kind));
        assertTrue(UsageRecommendations.projectOffersEnabled(getProject()));
        app.finish(app.snapshot().revision(), selected("science-data", "bioinformatics", ""));
        for (var kind : List.of(ProjectKind.NEXTFLOW, ProjectKind.SNAKEMAKE, ProjectKind.WDL, ProjectKind.CWL)) assertTrue(UsageRecommendations.recommends(getProject(), kind));
        assertFalse(UsageRecommendations.recommends(getProject(), ProjectKind.R)); assertFalse(UsageRecommendations.recommends(getProject(), ProjectKind.PYTHON));
        assertTrue(UsageRecommendations.recommends(getProject(), ProjectKind.JUPYTER));
    }

    public void testProviderPreviewRemainsLiteralAndReportsRequirementsWithoutCreatingRuntimeState() {
        var sdks = List.of(ProjectJdkTable.getInstance().getAllJdks());
        var selected = new UsageSelection(Set.of("ml-ai"), Set.of("remote-hpc", "containers", "databases"), Set.of("python", "r", "snakemake", "web"), Map.of());
        String preview = UsageChoices.preview(selected);
        assertTrue(preview.contains("R4Intellij")); assertTrue(preview.contains("SnakeCharm")); assertTrue(preview.contains("not bundled"));
        assertTrue(preview.contains("OpenSSH")); assertTrue(preview.contains("JDBC")); assertTrue(preview.contains("Docker/Podman"));
        assertEquals(sdks, List.of(ProjectJdkTable.getInstance().getAllJdks())); assertEquals(UsageSelection.GENERAL, app.snapshot().selection());
        assertNull(UsageChoices.text("<html><img src='https://invalid.example/image'>").getClientProperty("html"));
    }

    public void testActionsAndWelcomeEntryPointUseOneNativeWizardWithoutAutomaticDialogsInTests() {
        var manager = ActionManager.getInstance(); assertTrue(manager.getAction("org.openkaryon.karyoforge.usage.change") instanceof ChangeUsageAction);
        assertTrue(manager.getAction("org.openkaryon.karyoforge.usage.project") instanceof ChangeUsageAction.Local);
        var welcome = (ActionGroup) manager.getAction("WelcomeScreen.QuickStart");
        assertTrue(Arrays.asList(welcome.getChildren(null)).contains(manager.getAction("org.openkaryon.karyoforge.usage.change")));
        assertTrue(UsageOnboarding.pending()); assertFalse(UsageOnboarding.automaticAllowed(getProject()));
        new UsageWelcomeListener().welcomeScreenDisplayed(); assertEquals(UsageSnapshot.Onboarding.PENDING, app.snapshot().onboarding());
    }
}
