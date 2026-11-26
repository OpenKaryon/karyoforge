package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.redhat.devtools.lsp4ij.LanguageServersRegistry;

import java.util.List;

public final class CSharpEditorTest extends BasePlatformTestCase {
    public void testStockCSharpEditorSuppliesColorsCommentsAndBrackets() {
        String source = "class Fixture { static int Get() { return 42; } }\n";
        var file = myFixture.configureByText("Fixture.cs", source);
        assertEquals("C#", file.getFileType().getName());
        var highlighter = SyntaxHighlighterFactory.getSyntaxHighlighter(file.getFileType(), getProject(), file.getVirtualFile());
        var lexer = highlighter.getHighlightingLexer();
        lexer.start(source);
        boolean keywordColored = false;
        while (lexer.getTokenType() != null) {
            if ("return".equals(lexer.getTokenText())) keywordColored = highlighter.getTokenHighlights(lexer.getTokenType()).length > 0;
            lexer.advance();
        }
        assertTrue("The stock C# editor highlights keywords", keywordColored);
        myFixture.getEditor().getCaretModel().moveToOffset(0);
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE);
        assertTrue(myFixture.getEditor().getDocument().getText().startsWith("//"));
        myFixture.configureByText("Fixture.cs", "<caret>");
        myFixture.type("(");
        myFixture.checkResult("(<caret>)");
    }

    public void testCSharpSourceAndScriptExtensionsShareOneBinding() {
        var server = LanguageServersRegistry.getInstance().getServerDefinition(LanguagePack.CSHARP.serverId());
        assertNotNull(server);
        for (String file : List.of("Program.cs", "scratch.csx", "build.cake")) {
            assertTrue(LanguagePack.CSHARP.accepts(file));
            assertEquals("csharp", server.getLanguageId(file));
        }
        assertFalse(LanguagePack.CSHARP.accepts("settings.csproj"));
    }
}
