package org.openkaryon.karyoforge.languages.nextflow;

import com.intellij.lang.Commenter;
import com.intellij.lang.LanguageCommenters;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

public final class NextflowEditorTest extends BasePlatformTestCase {
    public void testScriptAndExactConfigNameOpenAsNextflow() {
        assertSame(NextflowFileType.INSTANCE, FileTypeManager.getInstance().getFileTypeByFileName("main.nf"));
        assertSame(NextflowFileType.INSTANCE, FileTypeManager.getInstance().getFileTypeByFileName("nextflow.config"));
        assertNotSame(NextflowFileType.INSTANCE, FileTypeManager.getInstance().getFileTypeByFileName("other.config"));
        var psi = myFixture.configureByText("nextflow.config", "profiles { local { process.cpus = 4 } }\n");
        assertSame(NextflowLanguage.INSTANCE, psi.getLanguage());
        assertSame(NextflowFileType.INSTANCE, psi.getFileType());
    }

    public void testStandaloneTokenColorsAndNativeEditorActions() {
        var highlighter = SyntaxHighlighterFactory.getSyntaxHighlighter(NextflowLanguage.INSTANCE, getProject(), null);
        assertEquals(DefaultLanguageHighlighterColors.KEYWORD, highlighter.getTokenHighlights(NextflowLexer.KEYWORD)[0]);
        assertEquals(DefaultLanguageHighlighterColors.STRING, highlighter.getTokenHighlights(NextflowLexer.STRING)[0]);
        assertEquals(DefaultLanguageHighlighterColors.BLOCK_COMMENT, highlighter.getTokenHighlights(NextflowLexer.BLOCK_COMMENT)[0]);
        var lexer = highlighter.getHighlightingLexer();
        String script = "#!/usr/bin/env nextflow\nworkflow {\n    println(\"\"\"x\n{}\"\"\")\n}\n";
        lexer.start(script);
        assertSame(NextflowLexer.LINE_COMMENT, lexer.getTokenType());
        int braces = 0;
        boolean foundMultilineString = false;
        while (lexer.getTokenType() != null) {
            if (lexer.getTokenType() == NextflowLexer.STRING) {
                assertEquals("\"\"\"x\n{}\"\"\"", lexer.getTokenText());
                foundMultilineString = true;
            }
            if (lexer.getTokenType() == NextflowLexer.LBRACE || lexer.getTokenType() == NextflowLexer.RBRACE) braces++;
            lexer.advance();
        }
        assertTrue(foundMultilineString);
        assertEquals(2, braces);

        myFixture.configureByText("main.nf", "workflow <caret>");
        myFixture.type('{');
        myFixture.checkResult("workflow {<caret>}");
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE);
        assertTrue(myFixture.getEditor().getDocument().getText().startsWith("//"));
        Commenter commenter = LanguageCommenters.INSTANCE.forLanguage(NextflowLanguage.INSTANCE);
        assertNotNull(commenter);
        assertEquals("/*", commenter.getBlockCommentPrefix());
        assertEquals("*/", commenter.getBlockCommentSuffix());
    }
}
