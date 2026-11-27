package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.redhat.devtools.lsp4ij.LanguageServersRegistry;
import org.jetbrains.plugins.textmate.TextMateFileType;
import org.jetbrains.plugins.textmate.TextMateService;
import org.jetbrains.plugins.textmate.language.syntax.lexer.TextMateElementType;

import java.util.List;

public final class HaskellEditorTest extends BasePlatformTestCase {
    public void testTheBundledHaskellGrammarTakesPrecedenceAndSupportsNativeComments() {
        var file = myFixture.configureByText("Greeting.hs", """
                module Greeting where
                greet name = "Hello " ++ name
                """);
        assertSame(TextMateFileType.INSTANCE, file.getFileType());
        var syntax = SyntaxHighlighterFactory.getSyntaxHighlighter(file.getFileType(), getProject(), file.getVirtualFile());
        var lexer = syntax.getHighlightingLexer();
        lexer.start(file.getText());
        assertTrue(lexer.getTokenType() instanceof TextMateElementType);
        var scope = ((TextMateElementType) lexer.getTokenType()).getScope();
        assertEquals("keyword.other.module.haskell", String.valueOf(scope.getScopeName()));

        myFixture.getEditor().getCaretModel().moveToOffset(0);
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE);
        assertTrue(myFixture.getEditor().getDocument().getText().startsWith("--"));
    }

    public void testHaskellRecognizesSourcesSignaturesAndBootFiles() {
        var pack = LanguagePack.HASKELL;
        var server = LanguageServersRegistry.getInstance().getServerDefinition(pack.serverId());
        assertNotNull(server);
        for (String name : List.of("Greeting.hs", "Greeting.hsig", "Greeting.hs-boot")) {
            assertEquals("haskell", server.getLanguageId(name));
            assertTrue(pack.accepts(name));
            var grammar = TextMateService.getInstance().getLanguageDescriptorByFileName(name);
            assertNotNull(name, grammar);
            assertEquals("source.haskell", grammar.getScopeName().toString());
            assertSame(TextMateFileType.INSTANCE, myFixture.configureByText(name, "greet :: String\n").getFileType());
        }
        assertFalse(pack.accepts("Greeting.hs.txt"));
        assertFalse(pack.accepts("Greeting.lhs"));
        assertFalse(LanguagePackSettings.getInstance().profile(pack).isConfigured());
    }
}
