package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.redhat.devtools.lsp4ij.LanguageServersRegistry;
import org.jetbrains.plugins.textmate.TextMateFileType;
import org.jetbrains.plugins.textmate.TextMateService;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

public final class M68kEditorTest extends BasePlatformTestCase {
    public void testBundledGrammarSupportsAssemblyFilesWithoutAnEnabledServer() {
        var server = LanguageServersRegistry.getInstance().getServerDefinition(LanguagePack.M68K.serverId());
        assertNotNull(server);
        for (String name : List.of("main.m68k", "main.68k", "main.asm68k")) {
            var grammar = TextMateService.getInstance().getLanguageDescriptorByFileName(name);
            assertNotNull(grammar);
            assertEquals("source.m68k", grammar.getScopeName().toString());
            assertTrue(LanguagePack.M68K.accepts(name));
            assertEquals("m68k", server.getLanguageId(name));
        }
        assertFalse(LanguagePack.M68K.accepts("main.asm"));
        assertFalse(LanguagePack.M68K.accepts("main.s"));

        var file = myFixture.configureByText("main.m68k", "start:\n\tmoveq #42,d0\n");
        assertSame(TextMateFileType.INSTANCE, file.getFileType());
        var syntax = SyntaxHighlighterFactory.getSyntaxHighlighter(file.getFileType(), getProject(), file.getVirtualFile());
        var lexer = syntax.getHighlightingLexer();
        lexer.start(file.getText());
        boolean colored = false;
        while (lexer.getTokenType() != null) {
            colored |= syntax.getTokenHighlights(lexer.getTokenType()).length > 0;
            lexer.advance();
        }
        assertTrue(colored);
        myFixture.getEditor().getCaretModel().moveToOffset(0);
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE);
        assertTrue(myFixture.getEditor().getDocument().getText().startsWith(";"));
        myFixture.configureByText("brackets.asm68k", "<caret>");
        myFixture.type("(");
        myFixture.checkResult("(<caret>)");
    }

    public void testBundleCacheRestoresResourcesAndRejectsAnUnsafeDirectory() throws Exception {
        var system = FileUtil.createTempDirectory("karyoforge-textmate", null, true);
        try {
            var names = M68kBundleProvider.RESOURCES;
            var bundle = BundledTextMateGrammar.materialize(system.toPath(), "m68k", names);
            var grammar = bundle.resolve("syntaxes/m68k.tmLanguage.json");
            String original = Files.readString(grammar);
            Files.writeString(grammar, original.replace("source.m68k", "source.test"));
            assertEquals(bundle, BundledTextMateGrammar.materialize(system.toPath(), "m68k", names));
            assertEquals(original, Files.readString(grammar));

            var invalidSystem = Files.createDirectory(system.toPath().resolve("blocked"));
            var existing = Files.writeString(invalidSystem.resolve("karyoforge"), "existing");
            assertThrows(IOException.class, () -> BundledTextMateGrammar.materialize(invalidSystem, "m68k", names));
            assertEquals("existing", Files.readString(existing));
        } finally {
            FileUtil.delete(system);
        }
    }
}
