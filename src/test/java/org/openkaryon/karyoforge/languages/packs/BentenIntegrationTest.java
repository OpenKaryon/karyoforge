package org.openkaryon.karyoforge.languages.packs;

import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.testFramework.PlatformTestUtil;
import com.redhat.devtools.lsp4ij.LSPFileSupport;
import com.redhat.devtools.lsp4ij.LSPIJUtils;
import com.redhat.devtools.lsp4ij.features.documentSymbol.LSPDocumentSymbolStructureViewFactory;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class BentenIntegrationTest extends NativeLanguageServerTestCase {
    public void testBentenReturnsSymbolsForTheCwlEditor() throws Exception {
        var python = Path.of(System.getProperty("karyoforge.benten.python")).toAbsolutePath();
        assertTrue("Supply a Python runtime with Benten installed using -PbentenPythonExecutable", Files.isRegularFile(python));
        var file = myFixture.addFileToProject("tool.cwl", CwlEditorTest.TOOL).getVirtualFile();
        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = python.toString();
        profile.arguments.addAll(List.of("-B", "-m", "benten", "--mode", "stdio"));

        withServer(LanguagePack.CWL, profile, file, (psi, wrapper) -> {
            var uri = LSPIJUtils.toUri(file);
            var opened = wrapper.getOpenedDocument(uri);
            assertNotNull(opened);
            PlatformTestUtil.waitForFuture(opened.getSynchronizer().getDidOpenFuture(), 30_000);
            var structure = StructureViewBuilder.PROVIDER.getStructureViewBuilder(file.getFileType(), file, getProject());
            assertNotNull("The platform opens Structure for CWL", structure);
            assertEquals(LSPDocumentSymbolStructureViewFactory.class, structure.getClass().getEnclosingClass());
            var params = new DocumentSymbolParams(new TextDocumentIdentifier(uri.toString()));
            var symbols = PlatformTestUtil.waitForFuture(LSPFileSupport.getSupport(psi).getDocumentSymbolSupport()
                    .getDocumentSymbols(params), 30_000);
            assertTrue(symbols.stream().anyMatch(symbol -> "baseCommand".equals(symbol.getDocumentSymbol().getName())));
        });
    }
}
