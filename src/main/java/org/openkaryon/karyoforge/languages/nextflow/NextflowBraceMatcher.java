package org.openkaryon.karyoforge.languages.nextflow;

import com.intellij.lang.BracePair;
import com.intellij.lang.PairedBraceMatcher;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;

public final class NextflowBraceMatcher implements PairedBraceMatcher {
    @Override
    public BracePair @NotNull [] getPairs() {
        return new BracePair[] {
                new BracePair(NextflowLexer.LPAREN, NextflowLexer.RPAREN, false),
                new BracePair(NextflowLexer.LBRACKET, NextflowLexer.RBRACKET, false),
                new BracePair(NextflowLexer.LBRACE, NextflowLexer.RBRACE, true)
        };
    }

    @Override
    public boolean isPairedBracesAllowedBeforeType(@NotNull IElementType left, IElementType next) {
        return true;
    }

    @Override public int getCodeConstructStart(PsiFile file, int offset) { return offset; }
}
