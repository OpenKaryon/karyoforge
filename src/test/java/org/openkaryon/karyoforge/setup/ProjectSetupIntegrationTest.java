package org.openkaryon.karyoforge.setup;

import com.intellij.execution.RunManager;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.ExtensionTestUtil;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.jetbrains.python.sdk.PythonSdkType;
import com.jetbrains.python.sdk.PythonSdkUtil;
import org.openkaryon.karyoforge.languages.nextflow.NextflowServerSettings;
import org.openkaryon.karyoforge.languages.packs.LanguagePack;
import org.openkaryon.karyoforge.languages.packs.LanguagePackSettings;
import org.openkaryon.karyoforge.run.ShellRunConfiguration;
import org.openkaryon.karyoforge.settings.RunPreferences;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public final class ProjectSetupIntegrationTest extends BasePlatformTestCase {
    private static final LightProjectDescriptor descriptor = new LightProjectDescriptor() {};
    private LanguagePackSettings.Profiles oldProfiles;
    private NextflowServerSettings.Settings oldNextflow;
    private boolean oldOffer;
    private List<Sdk> oldSdks;
    @Override protected LightProjectDescriptor getProjectDescriptor() {
        return descriptor;
    }
    @Override protected TempDirTestFixture createTempDirTestFixture() { return new TempDirTestFixtureImpl(); }
    @Override public void setUp() throws Exception { super.setUp(); oldProfiles = LanguagePackSettings.getInstance().getState(); oldNextflow = NextflowServerSettings.getInstance().getState(); oldOffer = SetupPreferences.getInstance().offersOnOpen(); oldSdks = List.of(ProjectJdkTable.getInstance().getAllJdks()); }
    @Override protected void tearDown() throws Exception {
        try {
            LanguagePackSettings.getInstance().loadState(oldProfiles); NextflowServerSettings.getInstance().loadState(oldNextflow); SetupPreferences.getInstance().setOfferOnOpen(oldOffer);
            WriteAction.run(() -> { for (var sdk : ProjectJdkTable.getInstance().getAllJdks()) if (!oldSdks.contains(sdk)) ProjectJdkTable.getInstance().removeJdk(sdk); });
            PropertiesComponent.getInstance(getProject()).unsetValue(ProjectSetupLauncher.DISMISSED);
        } finally { super.tearDown(); }
    }
    private Path root(String name) throws Exception { return myFixture.getTempDirFixture().findOrCreateDir(name).toNioPath(); }
    private Path file(Path root, String name) throws Exception { return Files.writeString(root.resolve(name), ""); }
    private SetupTools tools(Path home) { return new SetupTools(Map.of(), home, true); }
    private ProjectSetupApplier.ServerChoice server(LanguagePack pack, Path path, List<String> args) { return new ProjectSetupApplier.ServerChoice(pack, path, args, LanguagePackSettings.getInstance().profile(pack)); }
    private ProjectAssessment.Result assess(Path root, SetupTools tools) throws Exception { return ProjectAssessment.read(getProject(), root, tools, false, () -> {}); }

    public void testRunRecommendationUsesNativeDefaultsStorageSelectionAndDoesNotReplaceAnExistingName() throws Exception {
        Path root = root("run setup"); Path cabal = file(root, "cabal.exe"); var manager = RunManager.getInstance(getProject());
        var choice = new ProjectSetupApplier.RunChoice("Run (cabal)", cabal, List.of("run", "two words", ""));
        try {
            assertEquals(List.of("Run configuration: Run (cabal)"), ProjectSetupApplier.apply(getProject(), List.of(choice)));
            var stored = manager.findConfigurationByName("Run (cabal)"); assertNotNull(stored); assertSame(stored, manager.getSelectedConfiguration());
            var options = ((ShellRunConfiguration) stored.getConfiguration()).getOptions();
            assertEquals(com.intellij.util.execution.ParametersListUtil.join(List.of(cabal.toString())), options.getCommand());
            assertNull(options.getScript()); assertEquals(List.of("run", "two words", ""), com.intellij.util.execution.ParametersListUtil.parse(options.getArguments()));
            assertEquals("$PROJECT_DIR$", options.getWorkingDirectory());
            if (com.intellij.openapi.application.ApplicationManager.getApplication().getService(RunPreferences.class).getState().storeInProject) assertFalse(stored.isStoredInLocalWorkspace());
            assertTrue(ProjectSetupApplier.apply(getProject(), List.of(choice)).isEmpty()); assertSame(stored, manager.findConfigurationByName(choice.name()));
        } finally { var stored = manager.findConfigurationByName(choice.name()); if (stored != null) manager.removeConfiguration(stored); }
    }
    public void testFoundGoServerIsActionableReadyProfilesRemainReadyAndMissingRustNeedsManualSetup() throws Exception {
        Path root = root("go and rust"); file(root, "go.mod"); file(root, "Cargo.toml"); Path go = Files.createDirectories(root.resolve("home/go/bin")); Path binary = file(go, "gopls.exe");
        var state = new LanguagePackSettings.Profiles(); LanguagePackSettings.getInstance().loadState(state);
        var assessed = assess(root, tools(root.resolve("home"))); assertTrue(assessed.worthOffering());
        var item = assessed.items().stream().filter(i -> i.kind() == ProjectKind.GO).findFirst().orElseThrow(); assertEquals(ProjectAssessment.State.ACTIONABLE, item.state()); assertEquals(List.of(binary), item.executables()); assertEquals(List.of("serve"), item.arguments());
        assertEquals(ProjectAssessment.State.MANUAL, assessed.items().stream().filter(i -> i.kind() == ProjectKind.RUST).findFirst().orElseThrow().state());
        ProjectSetupApplier.apply(getProject(), List.of(server(LanguagePack.GO, binary, List.of("serve"))));
        var again = assess(root, tools(root.resolve("home"))); assertEquals(ProjectAssessment.State.READY, again.items().stream().filter(i -> i.kind() == ProjectKind.GO).findFirst().orElseThrow().state()); assertFalse(again.worthOffering());
    }
    public void testSelectedServerAndNextflowChangesRetainUnselectedProfilesAndAdvancedFields() throws Exception {
        Path root = root("selected servers"); Path go = file(root, "gopls.exe"); Path java = file(root, "java.exe"); Path jar = file(root, "language server.jar");
        var snapshot = LanguagePackSettings.getInstance().getState(); var profile = new LanguagePackSettings.Profile(); profile.environment.put("OWNED", "value"); profile.initializationOptions = "{\"owned\":true}"; snapshot.entries.put(LanguagePack.GO.key(), profile); LanguagePackSettings.getInstance().loadState(snapshot);
        var rust = LanguagePackSettings.getInstance().profile(LanguagePack.RUST);
        var nextflow = new ProjectSetupApplier.NextflowChoice(java, jar, NextflowServerSettings.getInstance().command());
        assertEquals(2, ProjectSetupApplier.apply(getProject(), List.of(server(LanguagePack.GO, go, List.of("serve")), nextflow)).size());
        var updated = LanguagePackSettings.getInstance().profile(LanguagePack.GO); assertTrue(updated.enabled); assertEquals(go.toString(), updated.executable); assertEquals(profile.environment, updated.environment); assertEquals(profile.initializationOptions, updated.initializationOptions);
        assertEquals(rust, LanguagePackSettings.getInstance().profile(LanguagePack.RUST)); assertEquals(ProjectSetupApplier.nextflowCommand(nextflow), NextflowServerSettings.getInstance().command());
    }
    public void testValidationOfTheEntireBatchRejectsMissingToolOrInvalidArgumentsBeforeMutatingAValidChoice() throws Exception {
        Path root = root("invalid batch"); Path go = file(root, "gopls.exe"); var before = LanguagePackSettings.getInstance().profile(LanguagePack.GO);
        for (var invalid : List.of(server(LanguagePack.RUST, root.resolve("missing.exe"), List.of()), server(LanguagePack.RUST, go, List.of("bad\0argument")))) {
            try { ProjectSetupApplier.apply(getProject(), List.of(server(LanguagePack.GO, go, List.of("serve")), invalid)); fail(); } catch (IllegalArgumentException expected) { }
            assertEquals(before, LanguagePackSettings.getInstance().profile(LanguagePack.GO));
        }
    }
    public void testStaleProfilesAndNextflowDraftsCannotOverwriteNewSettings() throws Exception {
        Path root = root("stale drafts"); Path go = file(root, "gopls.exe"); var stale = server(LanguagePack.GO, go, List.of("serve"));
        var snapshot = LanguagePackSettings.getInstance().getState(); var latest = new LanguagePackSettings.Profile(); latest.arguments = new ArrayList<>(List.of("latest")); snapshot.entries.put(LanguagePack.GO.key(), latest); LanguagePackSettings.getInstance().loadState(snapshot);
        try { ProjectSetupApplier.apply(getProject(), List.of(stale)); fail(); } catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("changed")); }
        assertEquals(latest, LanguagePackSettings.getInstance().profile(LanguagePack.GO));
        var choice = new ProjectSetupApplier.NextflowChoice(go, file(root, "server.jar"), "old command");
        try { ProjectSetupApplier.apply(getProject(), List.of(choice)); fail(); } catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("changed")); }
    }
    public void testCoreAssessmentAndPythonRecommendationsWorkWithoutTheOptionalLspAdapter() throws Exception {
        ExtensionTestUtil.maskExtensions(SetupLanguageSupport.EP, List.of(), getTestRootDisposable());
        Path root = root("without lsp"); file(root, "main.py"); file(root, "main.nf"); file(root, "go.mod"); Path binary = file(root, "gopls.exe");
        var assessed = assess(root, tools(root)); assertEquals(3, assessed.items().size()); assertNull(SetupLanguageSupport.current());
        assertTrue(assessed.items().stream().filter(i -> i.kind() == ProjectKind.GO || i.kind() == ProjectKind.NEXTFLOW).allMatch(i -> i.status().contains("LSP4IJ")));
        var before = LanguagePackSettings.getInstance().profile(LanguagePack.GO);
        try { ProjectSetupApplier.apply(getProject(), List.of(server(LanguagePack.GO, binary, List.of()))); fail(); } catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("LSP4IJ")); }
        assertEquals(before, LanguagePackSettings.getInstance().profile(LanguagePack.GO));
    }
    public void testSnakemakeReportsActualPluginStateAndInformationAloneIsNotOffered() throws Exception {
        Path root = root("snake recommendation"); file(root, "Snakefile"); var result = assess(root, tools(root)); var item = result.items().getFirst();
        assertEquals(ProjectKind.SNAKEMAKE, item.kind()); assertEquals(ProjectAssessment.pluginEnabled("SnakeCharm") ? ProjectAssessment.State.READY : ProjectAssessment.State.INFO, item.state()); assertTrue(item.status().contains("SnakeCharm")); assertFalse(result.worthOffering());
    }
    public void testProjectEnvironmentCandidatesNeedAnEnvironmentMarkerAndPreserveTheirInvocationPath() throws Exception {
        Path root = root("python environment candidates"); Path scripts = Files.createDirectories(root.resolve(".venv/Scripts")); file(root.resolve(".venv"), "pyvenv.cfg"); Path python = file(scripts, "python.exe");
        Path fake = Files.createDirectories(root.resolve("env/Scripts")); file(fake, "python.exe");
        var candidates = SetupPython.quick(List.of(root), tools(root), () -> {}); assertEquals(python, candidates.getFirst().executable()); assertEquals(SetupPython.Source.PROJECT_ENVIRONMENT, candidates.getFirst().source()); assertTrue(candidates.stream().noneMatch(c -> c.executable().equals(fake.resolve("python.exe"))));
        assertEquals(List.of(Path.of("C:\\Tools\\Python314\\python.exe"), Path.of("C:\\Program Files\\Python311\\python.exe")), SetupPython.parseLauncherList(" -V:3.14 * C:\\Tools\\Python314\\python.exe\n -V:3.11 C:\\Program Files\\Python311\\python.exe\nnot a launcher path\n"));
    }
    public void testCondaMarkerSupportsTheWindowsPrefixPythonWithoutLaunchingAManager() throws Exception {
        Path root = root("Conda candidate"); Path prefix = Files.createDirectory(root.resolve("env")); Files.createDirectory(prefix.resolve("conda-meta")); Path python = file(prefix, "python.exe");
        var candidates = SetupPython.quick(List.of(root), tools(root), () -> {});
        assertEquals(python, candidates.getFirst().executable()); assertEquals(SetupPython.Source.PROJECT_ENVIRONMENT, candidates.getFirst().source());
    }
    public void testDisabledSelectedServerKeepsItsArgumentsBeforeDiscoveredDefaultsAndSnapshotsAreDefensive() throws Exception {
        Path root = root("disabled server"); file(root, "go.mod"); Path chosen = file(root, "chosen-server.exe"); Path discovered = Files.createDirectories(root.resolve("home/go/bin")); file(discovered, "gopls.exe");
        var profile = new LanguagePackSettings.Profile(); profile.executable = chosen.toString(); profile.arguments = new ArrayList<>(List.of("custom argument", "")); profile.environment.put("OWNED", "value");
        var snapshot = LanguagePackSettings.getInstance().getState(); snapshot.entries.put(LanguagePack.GO.key(), profile); LanguagePackSettings.getInstance().loadState(snapshot);
        var item = assess(root, tools(root.resolve("home"))).items().getFirst(); assertEquals(ProjectAssessment.State.ACTIONABLE, item.state()); assertEquals(chosen, item.executables().getFirst()); assertEquals(profile.arguments, item.arguments());
        var copy = item.profile(); copy.environment.clear(); assertEquals(profile.environment, item.profile().environment); assertEquals(profile.environment, LanguagePackSettings.getInstance().profile(LanguagePack.GO).environment);
    }
    public void testDialogCloseDiscardsOfferAndSelectedChoices() throws Exception {
        Path root = root("dialog evidence"); file(root, "main.py"); var result = assess(root, tools(root)); boolean before = SetupPreferences.getInstance().offersOnOpen();
        var dialog = new ProjectSetupDialog(getProject(), result);
        try { dialog.offer.setSelected(!before); dialog.doCancelAction(); assertEquals(before, SetupPreferences.getInstance().offersOnOpen()); }
        finally { Disposer.dispose(dialog.getDisposable()); }
        assertEquals(oldProfiles.entries, LanguagePackSettings.getInstance().getState().entries);
    }
    public void testEntryPointsGlobalOfferAndProjectDismissalUseNativeStateWithoutOffersInTests() throws Exception {
        assertTrue(ActionManager.getInstance().getAction(ProjectSetupAction.ID) instanceof ProjectSetupAction); assertTrue(new SetupPreferences.Snapshot().offerOnOpen);
        var usage = org.openkaryon.karyoforge.usage.ApplicationUsagePreferences.getInstance(); var previous = usage.getState();
        try {
            usage.finish(usage.snapshot().revision(), new org.openkaryon.karyoforge.usage.UsageSelection(Set.of("development"), Set.of(), Set.of("python"), Map.of()));
            SetupPreferences.getInstance().setOfferOnOpen(true); assertTrue(ProjectSetupStartup.allowed(getProject())); assertFalse(ProjectSetupStartup.shouldOffer(getProject()));
            PropertiesComponent.getInstance(getProject()).setValue(ProjectSetupLauncher.DISMISSED, true); assertFalse(ProjectSetupStartup.allowed(getProject()));
            PropertiesComponent.getInstance(getProject()).unsetValue(ProjectSetupLauncher.DISMISSED); SetupPreferences.getInstance().setOfferOnOpen(false); assertFalse(ProjectSetupStartup.allowed(getProject()));
        } finally { usage.loadState(previous); }
    }
    public void testUneditedOfferDoesNotOverwritePreferenceChangedWhileDialogWasOpen() throws Exception {
        Path root = root("no technology"); SetupPreferences.getInstance().setOfferOnOpen(true); var dialog = new ProjectSetupDialog(getProject(), assess(root, tools(root)));
        try { SetupPreferences.getInstance().setOfferOnOpen(false); dialog.doOKAction(); assertFalse(SetupPreferences.getInstance().offersOnOpen()); }
        finally { if (!Disposer.isDisposed(dialog.getDisposable())) Disposer.dispose(dialog.getDisposable()); }
    }
    public void testUntrustedEvidenceIsRenderedAsLiteralTextWithoutAnHtmlView() throws Exception {
        Path root = root("literal evidence"); file(root, "main.py"); var result = assess(root, tools(root)); var item = result.items().getFirst();
        String hostile = "<html><img src='https://invalid.example/evidence'>";
        var changed = new ProjectAssessment.Item(item.kind(), new ProjectScan.Match(1, List.of(hostile)), item.state(), item.status(), item.interpreters(), item.modules(), item.executables(), item.arguments(), item.javas(), item.runs(), item.profile(), item.nextflowCommand());
        var dialog = new ProjectSetupDialog(getProject(), new ProjectAssessment.Result(List.of(changed), result.scan()));
        try {
            var found = new ArrayList<javax.swing.JTextArea>(); collectText(dialog.createCenterPanel(), found);
            var evidence = found.stream().filter(area -> area.getText().contains(hostile)).findFirst().orElseThrow();
            assertFalse(evidence.isEditable()); assertNull(evidence.getClientProperty("html"));
        } finally { Disposer.dispose(dialog.getDisposable()); }
    }
    private static void collectText(java.awt.Container parent, List<javax.swing.JTextArea> found) {
        for (var component : parent.getComponents()) { if (component instanceof javax.swing.JTextArea text) found.add(text); if (component instanceof java.awt.Container child) collectText(child, found); }
    }
    public void testModuleChoiceCannotReplaceAnInterpreterSelectedAfterAssessment() throws Exception {
        Path root = root("stale module"); Path python = file(root, "python.exe");
        var choice = new ProjectSetupApplier.PythonChoice(python, List.of(new ProjectAssessment.ModuleState(getModule(), ModuleRootManager.getInstance(getModule()).getSdk())));
        Sdk sdk = ProjectJdkTable.getInstance().createSdk("new manually selected SDK", PythonSdkType.getInstance());
        var model = sdk.getSdkModificator(); model.setHomePath(python.toString()); model.setVersionString("Python 3.14.0"); WriteAction.run(model::commitChanges);
        WriteAction.run(() -> { ProjectJdkTable.getInstance().addJdk(sdk); com.intellij.openapi.roots.ModuleRootModificationUtil.setModuleSdk(getModule(), sdk); });
        try { ProjectSetupApplier.apply(getProject(), List.of(choice)); fail(); } catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("changed")); }
        assertSame(sdk, PythonSdkUtil.findPythonSdk(getModule()));
    }
    public void testModuleChoiceCannotUndoAChangedSdkInheritancePreference() throws Exception {
        Path root = root("SDK inheritance"); Path python = file(root, "python.exe");
        var initial = new ProjectAssessment.ModuleState(getModule(), ModuleRootManager.getInstance(getModule()).getSdk());
        WriteAction.run(() -> {
            var model = ModuleRootManager.getInstance(getModule()).getModifiableModel();
            if (initial.inherited()) model.setSdk(initial.sdk()); else model.inheritSdk();
            model.commit();
        });
        try { ProjectSetupApplier.apply(getProject(), List.of(new ProjectSetupApplier.PythonChoice(python, List.of(initial)))); fail(); }
        catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("changed")); }
        assertEquals(!initial.inherited(), ModuleRootManager.getInstance(getModule()).isSdkInherited());
    }
}
