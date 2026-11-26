package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.redhat.devtools.lsp4ij.LanguageServersRegistry;

import java.util.Map;

public final class CCppEditorTest extends BasePlatformTestCase {
    public void testThePlatformKeepsItsCAndCppEditorAssociations() {
        for (var source : Map.of(
                "main.c", "int main(void) { return 42; }\n",
                "main.cpp", "constexpr int answer = 42;\n").entrySet()) {
            String name = source.getKey();
            String text = source.getValue();
            var file = myFixture.configureByText(name, text);
            assertEquals("C++", file.getFileType().getName());
            var highlighter = SyntaxHighlighterFactory.getSyntaxHighlighter(file.getFileType(), getProject(), file.getVirtualFile());
            var lexer = highlighter.getHighlightingLexer();
            lexer.start(text);
            boolean colored = false;
            while (lexer.getTokenType() != null) {
                assertTrue(lexer.getTokenStart() < lexer.getTokenEnd());
                colored |= highlighter.getTokenHighlights(lexer.getTokenType()).length > 0;
                lexer.advance();
            }
            assertTrue("The platform highlighter colors C and C++ code", colored);

            myFixture.getEditor().getCaretModel().moveToOffset(0);
            myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE);
            assertTrue(myFixture.getEditor().getDocument().getText().startsWith("//"));
            myFixture.configureByText(name, "<caret>");
            myFixture.type("(");
            myFixture.checkResult("(<caret>)");
        }
    }

    public void testCppModulesAndHeadersUseTheSameServerWithDistinctLanguageIds() {
        var server = LanguageServersRegistry.getInstance().getServerDefinition(LanguagePack.C_CPP.serverId());
        assertNotNull(server);
        for (var binding : Map.of(
                "main.c", "c", "preprocessed.i", "c", "main.cpp", "cpp", "interface.cppm", "cpp",
                "header.hpp.in", "cpp", "header.h", "cpp", "library.ixx", "cpp").entrySet()) {
            assertTrue(LanguagePack.C_CPP.accepts(binding.getKey()));
            assertEquals(binding.getValue(), server.getLanguageId(binding.getKey()));
        }
        assertFalse(LanguagePack.C_CPP.accepts("Cargo.toml"));
    }
}
