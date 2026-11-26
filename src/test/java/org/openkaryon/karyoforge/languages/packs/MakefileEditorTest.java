package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.redhat.devtools.lsp4ij.LanguageServersRegistry;
import org.jetbrains.plugins.textmate.TextMateFileType;
import org.jetbrains.plugins.textmate.TextMateService;

import java.util.List;

public final class MakefileEditorTest extends BasePlatformTestCase {
    public void testMakefileUsesStockTextMateHighlightingAndEditorActions() {
        var file = myFixture.configureByText("Makefile", "SAMPLE := value\nall: $(SAMPLE)\n\t@echo done\n");
        assertSame(TextMateFileType.INSTANCE, file.getFileType());
        var grammar = TextMateService.getInstance().getLanguageDescriptorByFileName("Makefile");
        assertNotNull(grammar);
        assertEquals("source.makefile", grammar.getScopeName().toString());

        var highlighter = SyntaxHighlighterFactory.getSyntaxHighlighter(file.getFileType(), getProject(), file.getVirtualFile());
        var lexer = highlighter.getHighlightingLexer();
        lexer.start(file.getText());
        boolean colored = false;
        while (lexer.getTokenType() != null) {
            colored |= highlighter.getTokenHighlights(lexer.getTokenType()).length > 0;
            lexer.advance();
        }
        assertTrue(colored);
        myFixture.getEditor().getCaretModel().moveToOffset(0);
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE);
        assertTrue(myFixture.getEditor().getDocument().getText().startsWith("#"));
        myFixture.configureByText("Makefile", "<caret>");
        myFixture.type("(");
        myFixture.checkResult("(<caret>)");
    }

    public void testMakefileBindingCoversNamedFilesAndIncludedFragments() {
        var server = LanguageServersRegistry.getInstance().getServerDefinition(LanguagePack.MAKEFILE.serverId());
        assertNotNull(server);
        for (String file : List.of("Makefile", "makefile", "GNUmakefile", "OCamlMakefile", "rules.mk", "rules.mak")) {
            assertTrue(LanguagePack.MAKEFILE.accepts(file));
            assertEquals("makefile", server.getLanguageId(file));
        }
        assertFalse(LanguagePack.MAKEFILE.accepts("example-Makefile"));
        assertFalse(LanguagePack.MAKEFILE.accepts("Makefile.txt"));
    }
}
