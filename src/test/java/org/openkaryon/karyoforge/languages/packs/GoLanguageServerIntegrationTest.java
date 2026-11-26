package org.openkaryon.karyoforge.languages.packs;

import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.application.impl.NonBlockingReadActionImpl;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.testFramework.fixtures.CodeInsightTestFixture;
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.redhat.devtools.lsp4ij.LSPFileSupport;
import com.redhat.devtools.lsp4ij.LSPIJUtils;
import com.redhat.devtools.lsp4ij.LanguageServerWrapper;
import com.redhat.devtools.lsp4ij.LanguageServiceAccessor;
import com.redhat.devtools.lsp4ij.features.diagnostics.LSPDiagnosticsCollector;
import com.redhat.devtools.lsp4ij.features.navigation.LSPGotoDeclarationHandler;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public final class GoLanguageServerIntegrationTest extends BasePlatformTestCase {
    private static final String ASYNC_PROGRESS = "intellij.progress.task.ignoreHeadless";
    private static final String UNKNOWN = "missingGoFunction";

    @Override
    protected CodeInsightTestFixture createMyFixture() {
        try {
            Path workspace = FileUtil.createTempDirectory("karyoforge-go-", "", true).toPath();
            var factory = IdeaTestFixtureFactory.getFixtureFactory();
            var builder = factory.createFixtureBuilder(getTestName(false), workspace, false);
            builder.addModule(EmptyModuleFixtureBuilder.class).addContentRoot(workspace.toString());
            return factory.createCodeInsightFixture(builder.getFixture(), new TempDirTestFixtureImpl() {
                @Override protected Path doCreateTempDirectory() { return workspace; }
            });
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    public void testInstalledGoplsServesNativeDefinitionsSymbolsAndDiagnostics() throws Exception {
        Path executable = Path.of(System.getProperty("karyoforge.gopls.executable"));
        assertTrue("Supply an installed gopls with -PgoplsExecutable", Files.isRegularFile(executable));
        Path workspace = Path.of(myFixture.getTempDirFixture().getTempDirPath());
        assertEquals(workspace.toRealPath(), Path.of(getProject().getBasePath()).toRealPath());
        Path caches = Files.createDirectories(workspace.resolve("tool-caches"));
        myFixture.addFileToProject("go.mod", "module example.com/karyoforge/editor\n\ngo 1.26.0\n");
        var helper = myFixture.addFileToProject("helper.go", "package main\n\nfunc sample() int { return 42 }\n").getVirtualFile();
        String source = "package main\n\nfunc main() {\n\tprintln(sample())\n\t" + UNKNOWN + "()\n}\n";
        var file = myFixture.addFileToProject("main.go", source).getVirtualFile();

        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = executable.toAbsolutePath().toString();
        profile.arguments.add("serve");
        profile.environment.putAll(Map.ofEntries(
                Map.entry("GOTOOLCHAIN", "local"),
                Map.entry("GOPROXY", "off"),
                Map.entry("GOSUMDB", "off"),
                Map.entry("GOWORK", "off"),
                Map.entry("GOENV", "off"),
                Map.entry("GOFLAGS", "-mod=readonly"),
                Map.entry("GOPACKAGESDRIVER", "off"),
                Map.entry("GOTELEMETRY", "off"),
                Map.entry("GOCACHE", caches.resolve("build").toString()),
                Map.entry("GOMODCACHE", caches.resolve("modules").toString()),
                Map.entry("GOPATH", caches.resolve("gopath").toString()),
                Map.entry("GOPLSCACHE", caches.resolve("gopls").toString())));
        profile.serverSettings = "{\"gopls\":{\"staticcheck\":false}}";
        profile.validate();

        var settings = LanguagePackSettings.getInstance();
        var previous = settings.getState();
        String oldProgress = System.getProperty(ASYNC_PROGRESS);
        settings.setProfile(LanguagePack.GO, profile);
        System.setProperty(ASYNC_PROGRESS, "true");

        LanguageServerWrapper wrapper = null;
        ProcessHandle process = null;
        try {
            myFixture.configureFromExistingVirtualFile(file);
            var psi = myFixture.getFile();
            assertTrue(new PackDocumentMatcher.Go().match(file, getProject()));
            var servers = PlatformTestUtil.waitForFuture(LanguageServiceAccessor.getInstance(getProject())
                    .getLanguageServers(psi, features -> true, features -> true), 60_000);
            assertEquals(1, servers.size());
            wrapper = servers.getFirst().getServerWrapper();
            assertEquals(LanguagePack.GO.serverId(), wrapper.getServerDefinition().getId());
            var pid = wrapper.getCurrentProcessId();
            assertNotNull(pid);
            process = ProcessHandle.of(pid).orElseThrow();

            PlatformTestUtil.waitWithEventsDispatching("gopls publishes an undefined-function diagnostic",
                    () -> reportsUnknownFunction(psi), 75);
            int offset = source.indexOf("sample()") + 2;
            var editor = myFixture.getEditor();
            var definitions = PlatformTestUtil.waitForFuture(CompletableFuture.supplyAsync(() -> ReadAction.compute(() ->
                    new LSPGotoDeclarationHandler().getGotoDeclarationTargets(psi.findElementAt(offset), offset, editor))), 30_000);
            assertEquals(1, definitions.length);
            assertEquals(helper, definitions[0].getContainingFile().getVirtualFile());

            assertNotNull("The platform Structure view must offer a builder for Go",
                    StructureViewBuilder.PROVIDER.getStructureViewBuilder(file.getFileType(), file, getProject()));
            var identifier = new TextDocumentIdentifier(LSPIJUtils.toUri(file).toString());
            var symbols = PlatformTestUtil.waitForFuture(LSPFileSupport.getSupport(psi).getDocumentSymbolSupport()
                    .getDocumentSymbols(new DocumentSymbolParams(identifier)), 30_000);
            assertTrue(symbols.stream().anyMatch(symbol -> "main".equals(symbol.getDocumentSymbol().getName())));

            var document = FileDocumentManager.getInstance().getDocument(file);
            assertNotNull(document);
            WriteCommandAction.runWriteCommandAction(getProject(),
                    () -> document.setText(source.replace(UNKNOWN + "()", "println(7)")));
            PlatformTestUtil.waitWithEventsDispatching("gopls clears the diagnostic after editing",
                    () -> !reportsUnknownFunction(psi), 45);
        } finally {
            settings.setEnabled(LanguagePack.GO, false);
            try {
                FileEditorManager.getInstance(getProject()).closeFile(file);
                NonBlockingReadActionImpl.waitForAsyncTaskCompletion();
                if (wrapper != null) PlatformTestUtil.waitForFuture(wrapper.stop(), 20_000);
                if (process != null) {
                    var ownedProcess = process;
                    PlatformTestUtil.waitWithEventsDispatching("The owned gopls process exits",
                            () -> !ownedProcess.isAlive(), 10);
                }
            } finally {
                if (process != null && process.isAlive()) process.destroyForcibly();
                settings.loadState(previous);
                if (oldProgress == null) System.clearProperty(ASYNC_PROGRESS);
                else System.setProperty(ASYNC_PROGRESS, oldProgress);
            }
        }
    }

    private static boolean reportsUnknownFunction(PsiFile file) {
        var diagnostics = new LSPDiagnosticsCollector(file).collect();
        return diagnostics != null && diagnostics.stream().anyMatch(info -> info.getDescription() != null
                && info.getDescription().contains(UNKNOWN));
    }
}
