package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.redhat.devtools.lsp4ij.LanguageServersRegistry;
import org.jetbrains.plugins.textmate.TextMateFileType;
import org.jetbrains.plugins.textmate.TextMateService;
import org.jetbrains.plugins.textmate.language.syntax.lexer.TextMateElementType;

import java.util.HashSet;

public final class WdlEditorTest extends BasePlatformTestCase {
    public void testWdlGrammarHighlightsTasksShellCommandsAndPlaceholders() {
        var file = myFixture.configureByText("compose.wdl", """
                version 1.1
                task compose {
                    input {
                        String message
                    }
                    command <<<
                        echo ~{message}
                    >>>
                }
                """);
        assertSame(TextMateFileType.INSTANCE, file.getFileType());
        var grammar = TextMateService.getInstance().getLanguageDescriptorByFileName(file.getName());
        assertNotNull(grammar);
        assertEquals("source.wdl", grammar.getScopeName().toString());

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
        assertTrue(scopes.toString(), scopes.contains("source.shell.embedded.wdl"));
        assertTrue(scopes.toString(), scopes.contains("meta.other.placeholder.wdl"));
    }

    public void testWdlProfileAndNativeEditorActions() {
        var server = LanguageServersRegistry.getInstance().getServerDefinition(LanguagePack.WDL.serverId());
        assertNotNull(server);
        assertEquals("wdl", server.getLanguageId("workflow.wdl"));
        assertTrue(LanguagePack.WDL.accepts("workflow.wdl"));
        assertFalse(LanguagePack.WDL.accepts("workflow.wdl.txt"));
        assertFalse(LanguagePackSettings.getInstance().profile(LanguagePack.WDL).isConfigured());

        myFixture.configureByText("workflow.wdl", "workflow compose {}\n");
        myFixture.getEditor().getCaretModel().moveToOffset(0);
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE);
        assertTrue(myFixture.getEditor().getDocument().getText().startsWith("#"));

        myFixture.configureByText("pair.wdl", "workflow compose <caret>");
        myFixture.type("{");
        myFixture.checkResult("workflow compose {<caret>}");
    }
}
