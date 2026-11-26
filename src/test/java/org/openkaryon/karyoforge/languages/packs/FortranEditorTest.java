package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.redhat.devtools.lsp4ij.LanguageServersRegistry;
import com.redhat.devtools.lsp4ij.server.definition.LanguageServerDefinition;
import org.jetbrains.plugins.textmate.TextMateFileType;
import org.jetbrains.plugins.textmate.TextMateService;

import java.util.List;

public final class FortranEditorTest extends BasePlatformTestCase {
    public void testFreeAndFixedFormGrammarAssociationsShareTheFortranProfile() {
        var server = LanguageServersRegistry.getInstance().getServerDefinition(LanguagePack.FORTRAN.serverId());
        assertNotNull(server);
        assertFalse(LanguagePackSettings.getInstance().profile(LanguagePack.FORTRAN).isConfigured());
        assertAssociations(server, "source.fortran.free", List.of(
                ".f90", ".F90", ".f95", ".F95", ".f03", ".F03", ".f08", ".F08",
                ".f18", ".F18", ".fpp", ".FPP", ".pf", ".PF", ".fypp", ".FYPP"));
        assertAssociations(server, "source.fortran.fixed", List.of(".f", ".F", ".f77", ".F77", ".for", ".FOR"));
        assertFalse(LanguagePack.FORTRAN.accepts("code.f90.txt"));
    }

    private static void assertAssociations(LanguageServerDefinition server,
                                           String scope, List<String> extensions) {
        for (String extension : extensions) {
            String name = "code" + extension;
            assertTrue(name, LanguagePack.FORTRAN.accepts(name));
            assertEquals(name, "fortran", server.getLanguageId(name));
            var grammar = TextMateService.getInstance().getLanguageDescriptorByFileName(name);
            assertNotNull(name, grammar);
            assertEquals(name, scope, grammar.getScopeName().toString());
        }
    }

    public void testLexingCommentsAndBracketsUseTheNativeEditor() {
        assertHighlighted("fixed.F", "C fixed-form comment\n      program example\n      end\n");
        assertHighlighted("free.f90", "program example\n  print *, 42\nend program example\n");
        myFixture.getEditor().getCaretModel().moveToOffset(0);
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE);
        assertTrue(myFixture.getEditor().getDocument().getText().startsWith("!"));

        myFixture.configureByText("array.f90", "  print *, <caret>");
        myFixture.type("(");
        myFixture.checkResult("  print *, (<caret>)");
    }

    private void assertHighlighted(String name, String text) {
        var file = myFixture.configureByText(name, text);
        assertSame(TextMateFileType.INSTANCE, file.getFileType());
        var syntax = SyntaxHighlighterFactory.getSyntaxHighlighter(file.getFileType(), getProject(), file.getVirtualFile());
        var lexer = syntax.getHighlightingLexer();
        lexer.start(file.getText());
        while (lexer.getTokenType() != null) {
            if (syntax.getTokenHighlights(lexer.getTokenType()).length > 0) return;
            lexer.advance();
        }
        fail("The editor must highlight " + name);
    }
}
