package org.openkaryon.karyoforge.usage;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jdom.Element;
import org.openkaryon.karyoforge.database.sql.RunDatabaseSqlAction;
import org.openkaryon.karyoforge.database.ui.DatabasesToolWindowFactory;
import org.openkaryon.karyoforge.remote.RemoteToolWindowFactory;
import org.openkaryon.karyoforge.remote.SlurmJobService;
import org.openkaryon.karyoforge.run.RScriptRunType;
import org.openkaryon.karyoforge.run.NextflowRunType;
import org.openkaryon.karyoforge.run.SnakemakeRunType;
import org.openkaryon.karyoforge.run.JupyterRunType;
import org.openkaryon.karyoforge.setup.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import static org.openkaryon.karyoforge.usage.UsageCatalog.Capability.*;

public final class UsageVisibilityIntegrationTest extends BasePlatformTestCase {
    @Override protected com.intellij.testFramework.fixtures.TempDirTestFixture createTempDirTestFixture() {
        return new com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl();
    }
    private Element applicationBefore, projectBefore;
    private SlurmJobService.Snapshot jobsBefore;
    private ApplicationUsagePreferences application;
    @Override public void setUp() throws Exception {
        super.setUp(); application = ApplicationUsagePreferences.getInstance(); applicationBefore = application.getState();
        projectBefore = ProjectUsagePreferences.getInstance(getProject()).getState();
        jobsBefore = SlurmJobService.getInstance(getProject()).getState(); SlurmJobService.getInstance(getProject()).loadState(new SlurmJobService.Snapshot());
        ProjectUsagePreferences.getInstance(getProject()).loadState(new Element("usage").setAttribute("version", "1"));
        select(UsageSelection.GENERAL);
    }
    @Override protected void tearDown() throws Exception {
        try {
            var editors = FileEditorManager.getInstance(getProject()); for (var file : editors.getOpenFiles()) editors.closeFile(file);
            application.loadState(applicationBefore);
            ProjectUsagePreferences.getInstance(getProject()).loadState(projectBefore);
            SlurmJobService.getInstance(getProject()).loadState(jobsBefore);
        } finally { super.tearDown(); }
    }
    private void select(UsageSelection selection) { application.finish(application.snapshot().revision(), selection); }
    private AnActionEvent event(VirtualFile file) {
        var context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, getProject());
        if (file != null) context.add(CommonDataKeys.VIRTUAL_FILE, file).add(CommonDataKeys.EDITOR, myFixture.getEditor());
        return com.intellij.testFramework.TestActionEvent.createTestEvent(context.build());
    }
    private boolean shown(String id, VirtualFile file) {
        var event = event(file); ActionManager.getInstance().getAction(id).update(event); return event.getPresentation().isVisible();
    }

    public void testGeneralEditingHasNoUnrelatedActionsAndDirectInvocationCannotBypassTheGate() {
        var file = myFixture.configureByText("notes.txt", "ordinary text").getVirtualFile();
        var ids = List.of("study.new", "remote.open", "python.chooseInterpreter", "python.createEnvironment", "python.useProjectEnvironment",
                "python.managePackages", "python.installRequirements", "python.installProject", "python.openConsole", "python.openTerminal");
        var runs = List.copyOf(RunManager.getInstance(getProject()).getAllSettings());
        for (String suffix : ids) {
            String id = "org.openkaryon.karyoforge." + suffix; assertFalse(id, shown(id, file));
            ActionManager.getInstance().getAction(id).actionPerformed(event(file));
        }
        assertEquals(runs, RunManager.getInstance(getProject()).getAllSettings()); assertEquals(UsageSelection.GENERAL, application.snapshot().selection());
        assertTrue(shown("org.openkaryon.karyoforge.setup.project", file)); assertTrue(shown("org.openkaryon.karyoforge.notebook.new", file));
        assertTrue(shown("org.openkaryon.karyoforge.dag.open", file)); assertTrue(shown("org.openkaryon.karyoforge.workflowPalette", file));
    }

    public void testPythonAndSqlFileContextRetainTheirOwnActionsWithoutEnablingModules() {
        var python = myFixture.configureByText("main.py", "print(1)").getVirtualFile();
        for (String suffix : List.of("chooseInterpreter", "createEnvironment", "useProjectEnvironment", "managePackages", "installRequirements", "installProject", "openConsole", "openTerminal"))
            assertTrue(suffix, shown("org.openkaryon.karyoforge.python." + suffix, python));
        assertFalse(shown("org.openkaryon.karyoforge.study.new", python));
        var sql = myFixture.configureByText("query.sql", "SELECT 1").getVirtualFile();
        var action = new RunDatabaseSqlAction(); var event = event(sql); action.update(event); assertTrue(event.getPresentation().isVisible());
        assertTrue(new DatabasesToolWindowFactory().shouldBeAvailable(getProject()));
        assertTrue(application.snapshot().selection().modules().isEmpty());
        var notes = myFixture.configureByText("plain.txt", "nothing to execute").getVirtualFile();
        var noteEvent = event(notes); action.update(noteEvent); assertFalse(noteEvent.getPresentation().isVisible());
    }

    public void testUnselectedFileViewsDoNotEnableStudyOrRemoteWorkflows() {
        for (String name : List.of("data.csv", "README.md", "analysis.ipynb", "reference.fasta", "variants.vcf", "genes.gff", "regions.bed", "run.log")) {
            var file = myFixture.configureByText(name, "").getVirtualFile();
            assertTrue(name, CapabilityResolver.resolve(UsageUi.request(getProject(), file), COMMON_FILES).visible());
            assertTrue(CapabilityResolver.resolve(UsageUi.request(getProject(), file), FILE_EXECUTION).visible());
            assertFalse(shown("org.openkaryon.karyoforge.study.new", file)); assertFalse(shown("org.openkaryon.karyoforge.remote.open", file));
        }
        assertEquals(UsageSelection.GENERAL, application.snapshot().selection());
    }

    public void testIndependentWorkOwnersSurviveManualOffUntilTheLastOwnerReleasesThem() {
        select(new UsageSelection(Set.of("everyday"), Set.of(), Set.of(), Map.of("databases", false, "remote-hpc", false)));
        var ui = UsageUi.getInstance(getProject()); var first = ui.retain(DATABASES); var second = ui.retain(DATABASES); var remote = ui.retain(REMOTE_HPC);
        try {
            first.setRequired(true); second.setRequired(true); remote.setRequired(true);
            assertTrue(UsageUi.visible(getProject(), DATABASES, null)); assertTrue(UsageUi.visible(getProject(), REMOTE_HPC, null));
            Disposer.dispose(first); assertTrue(UsageUi.visible(getProject(), DATABASES, null));
            second.setRequired(false); assertFalse(UsageUi.visible(getProject(), DATABASES, null));
            assertTrue(UsageUi.visible(getProject(), REMOTE_HPC, null)); Disposer.dispose(remote);
            assertFalse(UsageUi.visible(getProject(), REMOTE_HPC, null));
            first.setRequired(true); assertFalse(UsageUi.visible(getProject(), DATABASES, null));
        } finally { if (!Disposer.isDisposed(first)) Disposer.dispose(first); Disposer.dispose(second); if (!Disposer.isDisposed(remote)) Disposer.dispose(remote); }
        assertTrue(application.snapshot().selection().modules().isEmpty());
    }

    public void testDisposedOwnerCannotBeReactivatedByALateBackgroundCompletion() throws Exception {
        var retention = UsageUi.getInstance(getProject()).retain(REMOTE_HPC); var start = new CountDownLatch(1);
        var worker = Executors.newSingleThreadExecutor();
        try {
            var completion = worker.submit(() -> { try { start.await(); for (int i=0;i<500;i++) retention.setRequired(true); } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); } });
            start.countDown(); Disposer.dispose(retention); completion.get(10, TimeUnit.SECONDS);
            assertFalse(UsageUi.getInstance(getProject()).activeCapabilities().contains(REMOTE_HPC));
        } finally { worker.shutdownNow(); if (!Disposer.isDisposed(retention)) Disposer.dispose(retention); }
    }

    public void testModuleActionsAndInitialWindowsUseTheSameLocalSelection() {
        assertFalse(new DatabasesToolWindowFactory().shouldBeAvailable(getProject())); assertFalse(new RemoteToolWindowFactory().shouldBeAvailable(getProject()));
        var local = ProjectUsagePreferences.getInstance(getProject());
        local.applyOverride(local.snapshot().revision(), new UsageSelection(Set.of("science-data"), Set.of("bioinformatics", "databases", "remote-hpc"), Set.of(), Map.of()));
        assertTrue(shown("org.openkaryon.karyoforge.study.new", null)); assertTrue(shown("org.openkaryon.karyoforge.remote.open", null));
        assertTrue(new DatabasesToolWindowFactory().shouldBeAvailable(getProject())); assertTrue(new RemoteToolWindowFactory().shouldBeAvailable(getProject()));
        assertEquals(UsageSelection.GENERAL, application.snapshot().selection());
    }

    public void testApplicationSettingsProvidersIgnoreProjectOverridesAndOpenFileFocus() {
        var remote = new UsageSettingsProviders.Remote(); var imports = new UsageSettingsProviders.Imports();
        assertFalse(remote.canCreateConfigurable()); assertFalse(imports.canCreateConfigurable());
        var local = ProjectUsagePreferences.getInstance(getProject()); local.applyOverride(local.snapshot().revision(),
                new UsageSelection(Set.of("development"), Set.of("remote-hpc"), Set.of("jvm"), Map.of()));
        myFixture.configureByText("main.py", ""); assertFalse(remote.canCreateConfigurable()); assertFalse(imports.canCreateConfigurable());
        select(new UsageSelection(Set.of("development"), Set.of("remote-hpc"), Set.of(), Map.of()));
        assertTrue(remote.canCreateConfigurable()); assertTrue(imports.canCreateConfigurable());
    }

    public void testRunCreationRecommendationsHideWithoutUnregisteringOrLosingSavedTypes() {
        var r = ConfigurationTypeUtil.findConfigurationType(RScriptRunType.class).getConfigurationFactories()[0];
        var nf = ConfigurationTypeUtil.findConfigurationType(NextflowRunType.class).getConfigurationFactories()[0];
        var snake = ConfigurationTypeUtil.findConfigurationType(SnakemakeRunType.class).getConfigurationFactories()[0];
        assertFalse(r.isApplicable(getProject())); assertFalse(nf.isApplicable(getProject())); assertFalse(snake.isApplicable(getProject()));
        assertTrue(ConfigurationTypeUtil.findConfigurationType(JupyterRunType.class).getConfigurationFactories()[0].isApplicable(getProject()));
        var manager = RunManager.getInstance(getProject()); var saved = manager.createConfiguration("Existing owned R run", r); manager.addConfiguration(saved);
        try {
            assertSame(saved, manager.findConfigurationByName(saved.getName()));
            select(new UsageSelection(Set.of("science-data"), Set.of("bioinformatics"), Set.of("r"), Map.of()));
            assertTrue(r.isApplicable(getProject())); assertTrue(nf.isApplicable(getProject())); assertTrue(snake.isApplicable(getProject()));
            select(UsageSelection.GENERAL); assertFalse(r.isApplicable(getProject())); assertSame(saved, manager.findConfigurationByName(saved.getName()));
        } finally { manager.removeConfiguration(saved); }
    }

    public void testPassiveAssessmentSkipsUnselectedKindsBeforeInterpreterOrServerDiscovery() throws Exception {
        Path root = myFixture.getTempDirFixture().findOrCreateDir("passive selection").toNioPath();
        Files.writeString(root.resolve("main.py"), ""); Files.writeString(root.resolve("go.mod"), ""); Files.writeString(root.resolve("main.nf"), "");
        var tools = new SetupTools(Map.of(), root.resolve("nonexistent home"), true);
        var seen = new ArrayList<ProjectKind>();
        var none = ProjectAssessment.read(getProject(), root, tools, false, kind -> { seen.add(kind); return false; }, () -> {});
        assertTrue(none.items().isEmpty()); assertEquals(Set.of(ProjectKind.PYTHON, ProjectKind.GO, ProjectKind.NEXTFLOW), Set.copyOf(seen));
        var one = ProjectAssessment.read(getProject(), root, tools, false, kind -> kind == ProjectKind.GO, () -> {});
        assertEquals(List.of(ProjectKind.GO), one.items().stream().map(ProjectAssessment.Item::kind).toList());
        assertEquals(UsageSelection.GENERAL, application.snapshot().selection());
    }
}
