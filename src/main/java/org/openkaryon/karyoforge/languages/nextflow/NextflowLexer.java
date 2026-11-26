package org.openkaryon.karyoforge.languages.nextflow;

import com.intellij.lexer.LexerBase;
import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

final class NextflowLexer extends LexerBase {
    static final IElementType KEYWORD = token("KEYWORD");
    static final IElementType IDENTIFIER = token("IDENTIFIER");
    static final IElementType STRING = token("STRING");
    static final IElementType NUMBER = token("NUMBER");
    static final IElementType LINE_COMMENT = token("LINE_COMMENT");
    static final IElementType BLOCK_COMMENT = token("BLOCK_COMMENT");
    static final IElementType OPERATOR = token("OPERATOR");
    static final IElementType LPAREN = token("LPAREN");
    static final IElementType RPAREN = token("RPAREN");
    static final IElementType LBRACE = token("LBRACE");
    static final IElementType RBRACE = token("RBRACE");
    static final IElementType LBRACKET = token("LBRACKET");
    static final IElementType RBRACKET = token("RBRACKET");

    private static final Set<String> KEYWORDS = Set.of(
            "workflow", "process", "include", "from", "def", "return", "if", "else",
            "for", "while", "in", "try", "catch", "finally", "throw", "new", "true", "false",
            "null", "input", "output", "take", "main", "emit", "script", "shell", "exec",
            "stub", "when", "val", "path", "tuple", "env", "stdin", "stdout", "each",
            "profiles", "params", "import", "as", "includeConfig");

    private CharSequence buffer = "";
    private int limit;
    private int start;
    private int end;
    private IElementType type;

    private static IElementType token(String name) {
        return new IElementType(name, NextflowLanguage.INSTANCE);
    }

    @Override
    public void start(@NotNull CharSequence text, int startOffset, int endOffset, int initialState) {
        buffer = text;
        limit = endOffset;
        start = startOffset;
        locateToken();
    }

    @Override public int getState() { return 0; }
    @Override public @Nullable IElementType getTokenType() { return type; }
    @Override public int getTokenStart() { return start; }
    @Override public int getTokenEnd() { return end; }
    @Override public @NotNull CharSequence getBufferSequence() { return buffer; }
    @Override public int getBufferEnd() { return limit; }

    @Override
    public void advance() {
        start = end;
        locateToken();
    }

    private void locateToken() {
        end = start;
        if (start >= limit) {
            type = null;
            return;
        }

        char first = buffer.charAt(end++);
        if (Character.isWhitespace(first)) {
            type = TokenType.WHITE_SPACE;
            while (end < limit && Character.isWhitespace(buffer.charAt(end))) end++;
        } else if (matches(start, "//") || start == 0 && matches(start, "#!")) {
            type = LINE_COMMENT;
            while (end < limit && buffer.charAt(end) != '\n' && buffer.charAt(end) != '\r') end++;
        } else if (matches(start, "/*")) {
            type = BLOCK_COMMENT;
            end = start + 2;
            while (end < limit && !matches(end, "*/")) end++;
            if (end < limit) end += 2;
        } else if (first == '"' || first == '\'') {
            type = STRING;
            String quote = String.valueOf(first);
            String triple = quote.repeat(3);
            consumeString(matches(start, triple) ? triple : quote);
        } else if (Character.isJavaIdentifierStart(first)) {
            while (end < limit && Character.isJavaIdentifierPart(buffer.charAt(end))) end++;
            type = KEYWORDS.contains(buffer.subSequence(start, end).toString()) ? KEYWORD : IDENTIFIER;
        } else if (Character.isDigit(first)) {
            type = NUMBER;
            while (end < limit && (Character.isDigit(buffer.charAt(end)) || buffer.charAt(end) == '_')) end++;
            if (end + 1 < limit && buffer.charAt(end) == '.' && Character.isDigit(buffer.charAt(end + 1))) {
                end++;
                while (end < limit && (Character.isDigit(buffer.charAt(end)) || buffer.charAt(end) == '_')) end++;
            }
        } else {
            type = switch (first) {
                case '(' -> LPAREN;
                case ')' -> RPAREN;
                case '{' -> LBRACE;
                case '}' -> RBRACE;
                case '[' -> LBRACKET;
                case ']' -> RBRACKET;
                default -> OPERATOR;
            };
        }
    }

    private void consumeString(String delimiter) {
        end = start + delimiter.length();
        while (end < limit) {
            char current = buffer.charAt(end);
            if (matches(end, delimiter)) {
                end += delimiter.length();
                return;
            }
            if (delimiter.length() == 1 && (current == '\r' || current == '\n')) return;
            end += current == '\\' && end + 1 < limit ? 2 : 1;
        }
    }

    private boolean matches(int offset, String value) {
        if (offset + value.length() > limit) return false;
        for (int index = 0; index < value.length(); index++) {
            if (buffer.charAt(offset + index) != value.charAt(index)) return false;
        }
        return true;
    }
}
