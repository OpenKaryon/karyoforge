package org.openkaryon.karyoforge.languages.packs;

import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.application.impl.NonBlockingReadActionImpl;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.testFramework.fixtures.CodeInsightTestFixture;
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.redhat.devtools.lsp4ij.DocumentContentSynchronizer;
import com.redhat.devtools.lsp4ij.LSPFileSupport;
import com.redhat.devtools.lsp4ij.LSPIJUtils;
import com.redhat.devtools.lsp4ij.LanguageServerWrapper;
import com.redhat.devtools.lsp4ij.LanguageServiceAccessor;
import com.redhat.devtools.lsp4ij.features.diagnostics.LSPDiagnosticsCollector;
import com.redhat.devtools.lsp4ij.features.navigation.LSPGotoDeclarationHandler;
import org.eclipse.lsp4j.DocumentSymbol;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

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
        var file = fixture.caller();
        withServer(pack, profile, file, (psi, wrapper) -> {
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
            Supplier<PsiElement[]> findDefinition = () -> ReadAction.compute(() ->
                    new LSPGotoDeclarationHandler().getGotoDeclarationTargets(psi.findElementAt(offset), offset, editor));
            var pendingDefinition = new AtomicReference<>(CompletableFuture.supplyAsync(findDefinition));
            PlatformTestUtil.waitWithEventsDispatching("The editor resolves a declaration in the indexed workspace", () -> {
                var request = pendingDefinition.get();
                if (!request.isDone()) return false;
                if (request.join().length > 0) return true;
                // A server can publish diagnostics before its index supplies declaration targets.
                LSPFileSupport.getSupport(psi).getDefinitionSupport().cancel();
                pendingDefinition.set(CompletableFuture.supplyAsync(findDefinition));
                return false;
            }, 40);
            var definitions = pendingDefinition.get().join();
            assertEquals(1, definitions.length);
            assertEquals(fixture.declaration(), definitions[0].getContainingFile().getVirtualFile());

            assertNotNull("The platform Structure view must offer a builder",
                    StructureViewBuilder.PROVIDER.getStructureViewBuilder(file.getFileType(), file, getProject()));
            var identifier = new TextDocumentIdentifier(LSPIJUtils.toUri(file).toString());
            var symbols = PlatformTestUtil.waitForFuture(LSPFileSupport.getSupport(psi).getDocumentSymbolSupport()
                    .getDocumentSymbols(new DocumentSymbolParams(identifier)), 30_000);
            assertTrue(symbols.stream().anyMatch(symbol -> hasSymbol(symbol.getDocumentSymbol(), fixture.symbol())));

            var opened = wrapper.getOpenedDocument(LSPIJUtils.toUri(file));
            assertNotNull(opened);
            var synchronizer = opened.getSynchronizer();
            assertNotNull(synchronizer);
            PlatformTestUtil.waitForFuture(synchronizer.getDidOpenFuture(), 30_000);
            assertSame(document, synchronizer.getDocument());
            WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText(fixture.fixedSource()));
            boolean unitModePull = synchronizer.isPullDiagnosticsSupported() && ApplicationManager.getApplication().isUnitTestMode();
            if (fixture.saveAfterEdit() || unitModePull) {
                PlatformTestUtil.waitForFuture(synchronizer.flushPendingChanges(), 30_000);
                FileDocumentManager.getInstance().saveDocument(document);
                PsiDocumentManager.getInstance(getProject()).commitDocument(document);
            }
            if (unitModePull) {
                // LSP4IJ unit mode can pull against the prior document before its queued change.
                synchronizer.refreshPullDiagnostic(DocumentContentSynchronizer.RefreshPullDiagnosticOrigin.ON_WORKSPACE_REFRESH);
            }
            PlatformTestUtil.waitWithEventsDispatching("The server clears the diagnostic after editing",
                    () -> !reportsDiagnostic(psi, fixture.diagnostic()), 45);
        });
    }

    protected final void withServer(LanguagePack pack, LanguagePackSettings.Profile profile,
                                    VirtualFile file, ServerUse use) throws Exception {
        profile.validate();
        var settings = LanguagePackSettings.getInstance();
        var previous = settings.getState();
        String oldProgress = System.getProperty(ASYNC_PROGRESS);
        settings.setProfile(pack, profile);
        // Let the LSP dispatcher finish asynchronous progress notifications in a headless fixture.
        System.setProperty(ASYNC_PROGRESS, "true");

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
            use.run(psi, wrapper);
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

    @FunctionalInterface
    protected interface ServerUse {
        void run(PsiFile file, LanguageServerWrapper wrapper) throws Exception;
    }

    protected static boolean hasSymbol(DocumentSymbol symbol, String name) {
        return name.equals(symbol.getName()) || (symbol.getChildren() != null
                && symbol.getChildren().stream().anyMatch(child -> hasSymbol(child, name)));
    }

    protected static boolean reportsDiagnostic(PsiFile file, String name) {
        var diagnostics = new LSPDiagnosticsCollector(file).collect();
        return diagnostics != null && diagnostics.stream().anyMatch(info -> info.getDescription() != null
                && info.getDescription().contains(name));
    }

    protected record Fixture(VirtualFile caller, VirtualFile declaration, String reference, String diagnostic,
                             String symbol, String fixedSource, boolean saveAfterEdit) {
        protected Fixture(VirtualFile caller, VirtualFile declaration, String reference, String diagnostic,
                          String symbol, String fixedSource) {
            this(caller, declaration, reference, diagnostic, symbol, fixedSource, false);
        }
    }
}
