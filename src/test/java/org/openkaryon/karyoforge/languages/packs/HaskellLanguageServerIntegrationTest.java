package org.openkaryon.karyoforge.languages.packs;

import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.testFramework.PlatformTestUtil;
import com.redhat.devtools.lsp4ij.LSPFileSupport;
import com.redhat.devtools.lsp4ij.LSPIJUtils;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

public final class HaskellLanguageServerIntegrationTest extends NativeLanguageServerTestCase {
    public void testHaskellProvidesDocumentSymbolsAndRefreshesDiagnostics() throws Exception {
        var executable = Path.of(System.getProperty("karyoforge.haskell.executable")).toAbsolutePath();
        var ghcDirectory = Path.of(System.getProperty("karyoforge.haskell.ghcDirectory")).toAbsolutePath();
        var ghcBin = ghcDirectory.resolve("bin");
        assertTrue("Supply the installed HLS wrapper", Files.isRegularFile(executable));
        assertTrue("Supply the GHC directory for the HLS server",
                Files.isRegularFile(ghcBin.resolve(SystemInfo.isWindows ? "ghc.exe" : "ghc")));
        myFixture.addFileToProject("hie.yaml", """
                cradle:
                  direct:
                    arguments: [-i.]
                """);
        myFixture.addFileToProject("Greeting.hs", """
                module Greeting (greet) where

                greet :: String -> String
                greet name = "Hello " ++ name
                """);
        String source = """
                module Main where

                import Greeting (greet)

                main :: IO ()
                main = putStrLn (greet "KaryoForge") >> print missingValue
                """;
        var caller = myFixture.addFileToProject("Main.hs", source).getVirtualFile();
        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = executable.toString();
        profile.arguments.add("--lsp");
        profile.environment.put(SystemInfo.isWindows ? "Path" : "PATH",
                ghcBin + File.pathSeparator + executable.getParent() + File.pathSeparator + System.getenv("PATH"));
        profile.environment.put("XDG_CACHE_HOME", workspace().resolve("hls-cache").toString());

        withServer(LanguagePack.HASKELL, profile, caller, (psi, wrapper) -> {
            var uri = LSPIJUtils.toUri(caller);
            var opened = wrapper.getOpenedDocument(uri);
            assertNotNull(opened);
            var synchronizer = opened.getSynchronizer();
            PlatformTestUtil.waitForFuture(synchronizer.getDidOpenFuture(), 30_000);
            PlatformTestUtil.waitWithEventsDispatching("HLS reports the unresolved identifier",
                    () -> reportsDiagnostic(psi, "missingValue"), 90);

            assertNotNull(StructureViewBuilder.PROVIDER.getStructureViewBuilder(caller.getFileType(), caller, getProject()));
            var params = new DocumentSymbolParams(new TextDocumentIdentifier(uri.toString()));
            var symbols = PlatformTestUtil.waitForFuture(LSPFileSupport.getSupport(psi).getDocumentSymbolSupport()
                    .getDocumentSymbols(params), 30_000);
            assertTrue(symbols.stream().anyMatch(symbol -> hasSymbol(symbol.getDocumentSymbol(), "main")));

            var editor = myFixture.getEditor();
            WriteCommandAction.runWriteCommandAction(getProject(), () ->
                    editor.getDocument().setText(source.replace(" >> print missingValue", "")));
            PlatformTestUtil.waitWithEventsDispatching("HLS clears the diagnostic after editing",
                    () -> !reportsDiagnostic(psi, "missingValue"), 45);
        });
    }
}
