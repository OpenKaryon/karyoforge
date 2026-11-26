package org.openkaryon.karyoforge.languages.nextflow;

import com.intellij.lang.LanguageStructureViewBuilder;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.intellij.util.execution.ParametersListUtil;
import com.redhat.devtools.lsp4ij.LSPFileSupport;
import com.redhat.devtools.lsp4ij.LSPIJUtils;
import com.redhat.devtools.lsp4ij.LanguageServerWrapper;
import com.redhat.devtools.lsp4ij.LanguageServiceAccessor;
import com.redhat.devtools.lsp4ij.features.diagnostics.LSPDiagnosticsCollector;
import com.redhat.devtools.lsp4ij.features.navigation.LSPDefinitionParams;
import com.redhat.devtools.lsp4ij.features.navigation.LSPGotoDeclarationHandler;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class NextflowServerIntegrationTest extends BasePlatformTestCase {
    private static final LightProjectDescriptor DESCRIPTOR = new LightProjectDescriptor() {};
    private static final String HEADLESS_PROGRESS = "intellij.progress.task.ignoreHeadless";
    private static final String UNKNOWN = "missing_pipeline_function";
    private String previousProgressSetting;

    @Override protected LightProjectDescriptor getProjectDescriptor() { return DESCRIPTOR; }
    @Override protected TempDirTestFixture createTempDirTestFixture() { return new TempDirTestFixtureImpl(); }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        previousProgressSetting = System.getProperty(HEADLESS_PROGRESS);
        // Keep progress handlers asynchronous so the LSP dispatcher can receive the completion notification.
        System.setProperty(HEADLESS_PROGRESS, "true");
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            super.tearDown();
        } finally {
            if (previousProgressSetting == null) System.clearProperty(HEADLESS_PROGRESS);
            else System.setProperty(HEADLESS_PROGRESS, previousProgressSetting);
        }
    }

    public void testOfficialServerResolvesIncludesAndRefreshesDiagnostics() throws Exception {
        Path server = Path.of(System.getProperty("karyoforge.nextflow.server.jar"));
        assertTrue("Supply -PnextflowServerJar with a local Nextflow server archive", Files.isRegularFile(server));
        var root = Path.of(myFixture.getTempDirFixture().getTempDirPath());
        String rootUrl = VfsUtilCore.pathToUrl(root.toString().replace('\\', '/'));
        ModuleRootModificationUtil.updateModel(getModule(), model -> {
            for (var entry : model.getContentEntries()) model.removeContentEntry(entry);
            model.addContentEntry(rootUrl).addSourceFolder(rootUrl, false);
        });

        var helper = myFixture.addFileToProject("pipeline workspace/labels.nf",
                "def label(String name) {\n    return name.toUpperCase()\n}\n").getVirtualFile();
        String script = "include { label } from './labels'\n\nworkflow MAIN {\n    println label('sample')\n}\n"
                + "\nworkflow {\n    MAIN()\n}\n";
        var file = myFixture.addFileToProject("pipeline workspace/main.nf", script).getVirtualFile();
        String java = Path.of(System.getProperty("java.home"), "bin", SystemInfo.isWindows ? "java.exe" : "java").toString();

        var settings = NextflowServerSettings.getInstance();
        var original = settings.getState();
        settings.setCommand(ParametersListUtil.join(List.of(java, "-Xmx512m", "-jar", server.toAbsolutePath().toString())));

        LanguageServerWrapper wrapper = null;
        ProcessHandle process = null;
        try {
            myFixture.configureFromExistingVirtualFile(file);
            var psi = myFixture.getFile();
            var matches = PlatformTestUtil.waitForFuture(LanguageServiceAccessor.getInstance(getProject())
                    .getLanguageServers(psi, features -> true, features -> true), 30_000);
            assertEquals(1, matches.size());
            wrapper = matches.getFirst().getServerWrapper();
            assertEquals(NextflowServerFactory.ID, wrapper.getServerDefinition().getId());
            var pid = wrapper.getCurrentProcessId();
            assertNotNull(pid);
            process = ProcessHandle.of(pid).orElseThrow();
            assertNotNull(LanguageStructureViewBuilder.INSTANCE.getStructureViewBuilder(psi));

            var document = FileDocumentManager.getInstance().getDocument(file);
            assertNotNull(document);
            var identifier = new TextDocumentIdentifier(LSPIJUtils.toUri(file).toString());
            var support = LSPFileSupport.getSupport(psi);
            var symbols = PlatformTestUtil.waitForFuture(support.getDocumentSymbolSupport()
                    .getDocumentSymbols(new DocumentSymbolParams(identifier)), 30_000);
            var names = symbols.stream().map(symbol -> symbol.getDocumentSymbol().getName()).toList();
            assertTrue("The named workflow must appear in Structure: " + names
                            + "; diagnostics: " + new LSPDiagnosticsCollector(psi).collect(),
                    names.stream().anyMatch(name -> name.contains("MAIN")));

            int offset = script.indexOf("label('sample')") + 2;
            var targets = PlatformTestUtil.waitForFuture(CompletableFuture.supplyAsync(() -> ReadAction.compute(() ->
                    new LSPGotoDeclarationHandler().getGotoDeclarationTargets(psi.findElementAt(offset), offset,
                            myFixture.getEditor()))), 30_000);
            assertEquals("Native Go to Declaration must select the included file", 1, targets.length);
            assertEquals(helper, targets[0].getContainingFile().getVirtualFile());

            var locations = PlatformTestUtil.waitForFuture(support.getDefinitionSupport().getDefinitions(
                    new LSPDefinitionParams(identifier, LSPIJUtils.toPosition(offset, document), offset)), 30_000);
            assertTrue("The call must resolve to the included script", locations.stream()
                    .anyMatch(location -> helper.equals(LSPIJUtils.findResourceFor(location.location().getUri()))));

            var collector = new LSPDiagnosticsCollector(psi);
            WriteCommandAction.runWriteCommandAction(getProject(),
                    () -> document.setText("workflow {\n    " + UNKNOWN + "()\n}\n"));
            PlatformTestUtil.waitWithEventsDispatching("Nextflow reports the missing function",
                    () -> reportsMissingFunction(collector), 30);

            WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText(script));
            PlatformTestUtil.waitWithEventsDispatching("The stale diagnostic clears after the correction",
                    () -> !reportsMissingFunction(collector), 30);
        } finally {
            settings.setCommand("");
            try {
                FileEditorManager.getInstance(getProject()).closeFile(file);
                com.intellij.openapi.application.impl.NonBlockingReadActionImpl.waitForAsyncTaskCompletion();
                if (wrapper != null) PlatformTestUtil.waitForFuture(wrapper.stop(), 15_000);
                if (process != null) {
                    var ownedProcess = process;
                    PlatformTestUtil.waitWithEventsDispatching("The Nextflow child exits",
                            () -> !ownedProcess.isAlive(), 10);
                }
            } finally {
                if (process != null && process.isAlive()) process.destroyForcibly();
                settings.loadState(original);
            }
        }
    }

    private static boolean reportsMissingFunction(LSPDiagnosticsCollector collector) {
        var diagnostics = collector.collect();
        return diagnostics != null && diagnostics.stream().anyMatch(info -> info.getDescription() != null
                && info.getDescription().contains(UNKNOWN));
    }
}
