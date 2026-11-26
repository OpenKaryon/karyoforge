package org.openkaryon.karyoforge.languages.packs;

import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.application.impl.NonBlockingReadActionImpl;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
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
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

abstract class NativeLanguageServerTestCase extends BasePlatformTestCase {
    private static final String ASYNC_PROGRESS = "intellij.progress.task.ignoreHeadless";

    @Override
    protected CodeInsightTestFixture createMyFixture() {
        try {
            Path workspace = FileUtil.createTempDirectory("karyoforge-language-", "", true).toPath();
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

    protected final Path workspace() throws IOException {
        Path workspace = Path.of(myFixture.getTempDirFixture().getTempDirPath());
        assertEquals(workspace.toRealPath(), Path.of(getProject().getBasePath()).toRealPath());
        return workspace;
    }

    protected final void verifyServer(LanguagePack pack, LanguagePackSettings.Profile profile,
                                      Fixture fixture, VirtualFile... sharedFiles) throws Exception {
        profile.validate();
        var settings = LanguagePackSettings.getInstance();
        var previous = settings.getState();
        String oldProgress = System.getProperty(ASYNC_PROGRESS);
        settings.setProfile(pack, profile);
        // Let the LSP dispatcher finish asynchronous progress notifications in a headless fixture.
        System.setProperty(ASYNC_PROGRESS, "true");

        var file = fixture.caller();
        LanguageServerWrapper wrapper = null;
        ProcessHandle process = null;
        try {
            myFixture.configureFromExistingVirtualFile(file);
            var psi = myFixture.getFile();
            var servers = PlatformTestUtil.waitForFuture(LanguageServiceAccessor.getInstance(getProject())
                    .getLanguageServers(psi, features -> true, features -> true), 60_000);
            assertEquals(1, servers.size());
            wrapper = servers.getFirst().getServerWrapper();
            assertEquals(pack.serverId(), wrapper.getServerDefinition().getId());
            var pid = wrapper.getCurrentProcessId();
            assertNotNull(pid);
            process = ProcessHandle.of(pid).orElseThrow();
            assertTrue(process.isAlive());
            for (var sharedFile : sharedFiles) {
                var sharedPsi = PsiManager.getInstance(getProject()).findFile(sharedFile);
                assertNotNull(sharedPsi);
                var sharedServers = PlatformTestUtil.waitForFuture(LanguageServiceAccessor.getInstance(getProject())
                        .getLanguageServers(sharedPsi, features -> true, features -> true), 30_000);
                assertEquals(1, sharedServers.size());
                assertSame("Both documents must reuse one server process", wrapper, sharedServers.getFirst().getServerWrapper());
            }

            PlatformTestUtil.waitWithEventsDispatching("The server reports the expected diagnostic in the caller",
                    () -> reportsDiagnostic(psi, fixture.diagnostic()), 100);
            var editor = myFixture.getEditor();
            var document = FileDocumentManager.getInstance().getDocument(file);
            assertNotNull(document);
            String source = document.getText();
            int reference = source.indexOf(fixture.reference());
            assertTrue("The test reference exists", reference >= 0);
            int offset = reference + 2;
            var definitions = PlatformTestUtil.waitForFuture(CompletableFuture.supplyAsync(() -> ReadAction.compute(() ->
                    new LSPGotoDeclarationHandler().getGotoDeclarationTargets(psi.findElementAt(offset), offset, editor))), 30_000);
            assertEquals(1, definitions.length);
            assertEquals(fixture.declaration(), definitions[0].getContainingFile().getVirtualFile());

            assertNotNull("The platform Structure view must offer a builder",
                    StructureViewBuilder.PROVIDER.getStructureViewBuilder(file.getFileType(), file, getProject()));
            var identifier = new TextDocumentIdentifier(LSPIJUtils.toUri(file).toString());
            var symbols = PlatformTestUtil.waitForFuture(LSPFileSupport.getSupport(psi).getDocumentSymbolSupport()
                    .getDocumentSymbols(new DocumentSymbolParams(identifier)), 30_000);
            assertTrue(symbols.stream().anyMatch(symbol -> fixture.symbol().equals(symbol.getDocumentSymbol().getName())));

            WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText(fixture.fixedSource()));
            PlatformTestUtil.waitWithEventsDispatching("The server clears the diagnostic after editing",
                    () -> !reportsDiagnostic(psi, fixture.diagnostic()), 45);
        } finally {
            settings.setEnabled(pack, false);
            try {
                FileEditorManager.getInstance(getProject()).closeFile(file);
                NonBlockingReadActionImpl.waitForAsyncTaskCompletion();
                if (wrapper != null) PlatformTestUtil.waitForFuture(wrapper.stop(), 20_000);
                if (process != null) {
                    var ownedProcess = process;
                    PlatformTestUtil.waitWithEventsDispatching("The owned language server exits",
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

    private static boolean reportsDiagnostic(PsiFile file, String name) {
        var diagnostics = new LSPDiagnosticsCollector(file).collect();
        return diagnostics != null && diagnostics.stream().anyMatch(info -> info.getDescription() != null
                && info.getDescription().contains(name));
    }

    protected record Fixture(VirtualFile caller, VirtualFile declaration, String reference, String diagnostic,
                             String symbol, String fixedSource) {}
}
