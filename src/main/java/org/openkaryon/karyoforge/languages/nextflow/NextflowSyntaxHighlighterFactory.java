package org.openkaryon.karyoforge.languages.nextflow;

import com.intellij.lexer.Lexer;
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.fileTypes.SyntaxHighlighter;
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;

public final class NextflowSyntaxHighlighterFactory extends SyntaxHighlighterFactory {
    @Override
    public @NotNull SyntaxHighlighter getSyntaxHighlighter(Project project, VirtualFile file) {
        return new SyntaxHighlighterBase() {
            @Override public @NotNull Lexer getHighlightingLexer() { return new NextflowLexer(); }

            @Override
            public TextAttributesKey @NotNull [] getTokenHighlights(IElementType type) {
                if (type == NextflowLexer.KEYWORD) return pack(DefaultLanguageHighlighterColors.KEYWORD);
                if (type == NextflowLexer.STRING) return pack(DefaultLanguageHighlighterColors.STRING);
                if (type == NextflowLexer.NUMBER) return pack(DefaultLanguageHighlighterColors.NUMBER);
                if (type == NextflowLexer.LINE_COMMENT) return pack(DefaultLanguageHighlighterColors.LINE_COMMENT);
                if (type == NextflowLexer.BLOCK_COMMENT) return pack(DefaultLanguageHighlighterColors.BLOCK_COMMENT);
                if (type == NextflowLexer.OPERATOR) return pack(DefaultLanguageHighlighterColors.OPERATION_SIGN);
                return TextAttributesKey.EMPTY_ARRAY;
            }
        };
    }
}
