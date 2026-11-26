package org.openkaryon.karyoforge.languages.nextflow;

import com.intellij.extapi.psi.ASTWrapperPsiElement;
import com.intellij.extapi.psi.PsiFileBase;
import com.intellij.lang.ASTNode;
import com.intellij.lang.ParserDefinition;
import com.intellij.lang.PsiParser;
import com.intellij.lexer.Lexer;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.project.Project;
import com.intellij.psi.FileViewProvider;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IFileElementType;
import com.intellij.psi.tree.TokenSet;
import org.jetbrains.annotations.NotNull;

public final class NextflowParserDefinition implements ParserDefinition {
    private static final IFileElementType FILE = new IFileElementType(NextflowLanguage.INSTANCE);
    private static final TokenSet COMMENTS = TokenSet.create(NextflowLexer.LINE_COMMENT, NextflowLexer.BLOCK_COMMENT);
    private static final TokenSet STRINGS = TokenSet.create(NextflowLexer.STRING);

    @Override
    public @NotNull PsiParser createParser(Project project) {
        // Keep a lexical PSI for native editor actions. The language server validates the grammar.
        return (root, builder) -> {
            var file = builder.mark();
            while (!builder.eof()) builder.advanceLexer();
            file.done(root);
            return builder.getTreeBuilt();
        };
    }

    @Override public @NotNull Lexer createLexer(Project project) { return new NextflowLexer(); }
    @Override public @NotNull IFileElementType getFileNodeType() { return FILE; }
    @Override public @NotNull TokenSet getCommentTokens() { return COMMENTS; }
    @Override public @NotNull TokenSet getStringLiteralElements() { return STRINGS; }
    @Override public @NotNull PsiElement createElement(ASTNode node) { return new ASTWrapperPsiElement(node); }
    @Override public @NotNull PsiFile createFile(@NotNull FileViewProvider provider) { return new NextflowFile(provider); }

    private static final class NextflowFile extends PsiFileBase {
        private NextflowFile(FileViewProvider provider) {
            super(provider, NextflowLanguage.INSTANCE);
        }

        @Override public @NotNull FileType getFileType() { return NextflowFileType.INSTANCE; }
    }
}
