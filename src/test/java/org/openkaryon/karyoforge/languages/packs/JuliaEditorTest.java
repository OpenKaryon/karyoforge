package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.redhat.devtools.lsp4ij.LanguageServersRegistry;
import org.jetbrains.plugins.textmate.TextMateFileType;
import org.jetbrains.plugins.textmate.TextMateService;
import org.jetbrains.plugins.textmate.language.syntax.lexer.TextMateElementType;

import java.util.HashSet;

public final class JuliaEditorTest extends BasePlatformTestCase {
    static final String MODULE = """
            module Analysis
            export area
            area(r) = pi * r^2
            end
            """;

    public void testJuliaUsesTheBundledTextMateGrammarAndEditorActions() {
        var file = myFixture.configureByText("analysis.jl", MODULE);
        assertSame(TextMateFileType.INSTANCE, file.getFileType());
        var grammar = TextMateService.getInstance().getLanguageDescriptorByFileName(file.getName());
        assertNotNull(grammar);
        assertEquals("source.julia", grammar.getScopeName().toString());

        var syntax = SyntaxHighlighterFactory.getSyntaxHighlighter(file.getFileType(), getProject(), file.getVirtualFile());
        var lexer = syntax.getHighlightingLexer();
        var scopes = new HashSet<String>();
        lexer.start(file.getText());
        while (lexer.getTokenType() != null) {
            if (lexer.getTokenType() instanceof TextMateElementType token) {
                for (var scope = token.getScope(); scope != null; scope = scope.getParent()) {
                    scopes.add(String.valueOf(scope.getScopeName()));
                }
            }
            lexer.advance();
        }
        assertTrue(scopes.toString(), scopes.stream().anyMatch(scope -> scope.startsWith("keyword.") && scope.endsWith(".julia")));
        myFixture.getEditor().getCaretModel().moveToOffset(0);
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE);
        assertTrue(myFixture.getEditor().getDocument().getText().startsWith("#"));
    }

    public void testJuliaProfileRegistersItsLanguageIdAndMatchesItsSuffix() {
        var server = LanguageServersRegistry.getInstance().getServerDefinition(LanguagePack.JULIA.serverId());
        assertNotNull(server);
        assertEquals("julia", server.getLanguageId("analysis.jl"));
        assertTrue(LanguagePack.JULIA.accepts("analysis.jl"));
        assertFalse(LanguagePack.JULIA.accepts("analysis.jl.txt"));
        assertFalse(LanguagePackSettings.getInstance().profile(LanguagePack.JULIA).isConfigured());
    }
}
