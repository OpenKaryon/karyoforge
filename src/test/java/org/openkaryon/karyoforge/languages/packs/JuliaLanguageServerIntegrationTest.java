package org.openkaryon.karyoforge.languages.packs;

import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.testFramework.PlatformTestUtil;
import com.redhat.devtools.lsp4ij.LSPFileSupport;
import com.redhat.devtools.lsp4ij.LSPIJUtils;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class JuliaLanguageServerIntegrationTest extends NativeLanguageServerTestCase {
    public void testJuliaLanguageServerProvidesTheModuleFunctionInStructure() throws Exception {
        var executable = Path.of(System.getProperty("karyoforge.julia.executable")).toAbsolutePath();
        var serverProject = Path.of(System.getProperty("karyoforge.julia.serverProject")).toAbsolutePath();
        var depot = Path.of(System.getProperty("karyoforge.julia.depot")).toAbsolutePath();
        assertTrue("Supply an installed Julia executable", Files.isRegularFile(executable));
        assertTrue("Supply a Julia project with LanguageServer installed",
                Files.isRegularFile(serverProject.resolve("Project.toml")));
        assertTrue("Supply the prepared Julia depot", Files.isDirectory(depot));

        var file = myFixture.addFileToProject("analysis.jl", JuliaEditorTest.MODULE).getVirtualFile();
        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = executable.toString();
        profile.arguments.addAll(List.of("--startup-file=no", "--history-file=no", "--project=" + serverProject,
                "-e", "using LanguageServer; runserver()"));
        profile.environment.put("JULIA_DEPOT_PATH", depot.toString());
        profile.environment.put("JULIA_LOAD_PATH", "@" + File.pathSeparator + "@stdlib");
        profile.environment.put("JULIA_PKG_OFFLINE", "true");
        profile.environment.put("JULIA_PKG_PRECOMPILE_AUTO", "0");
        profile.environment.put("JULIA_NUM_THREADS", "2");

        withServer(LanguagePack.JULIA, profile, file, (psi, wrapper) -> {
            var uri = LSPIJUtils.toUri(file);
            var opened = wrapper.getOpenedDocument(uri);
            assertNotNull(opened);
            PlatformTestUtil.waitForFuture(opened.getSynchronizer().getDidOpenFuture(), 30_000);
            assertNotNull(StructureViewBuilder.PROVIDER.getStructureViewBuilder(file.getFileType(), file, getProject()));
            var params = new DocumentSymbolParams(new TextDocumentIdentifier(uri.toString()));
            var symbols = PlatformTestUtil.waitForFuture(LSPFileSupport.getSupport(psi).getDocumentSymbolSupport()
                    .getDocumentSymbols(params), 240_000);
            assertTrue(symbols.stream().anyMatch(symbol -> hasSymbol(symbol.getDocumentSymbol(), "area")));
        });
    }
}
