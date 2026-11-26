package org.openkaryon.karyoforge.dag;

final class DotTokenizer {
    enum Kind { BARE, LITERAL, BRACE_OPEN, BRACE_CLOSE, BRACKET_OPEN, BRACKET_CLOSE, COLON, EQUALS, SEPARATOR, ARROW, PLUS, END }

    record Token(Kind kind, String text, int offset) {
        boolean isIdentifier() { return kind == Kind.BARE || kind == Kind.LITERAL; }
    }

    private final String text;
    private final Runnable checkCanceled;
    private int offset;
    private Token current;
    private Token next;

    DotTokenizer(String text, Runnable checkCanceled) {
        this.text = text;
        this.checkCanceled = checkCanceled;
        if (text.startsWith("\uFEFF")) offset++;
    }

    Token peek() {
        if (current == null) current = scan();
        return current;
    }

    Token following() {
        peek();
        if (next == null) next = scan();
        return next;
    }

    boolean at(Kind kind) { return peek().kind() == kind; }

    Token take() {
        Token token = peek();
        current = next;
        next = null;
        return token;
    }

    void require(Kind kind) {
        if (!at(kind)) throw error(switch (kind) {
            case BRACE_OPEN -> "Expected '{'";
            case EQUALS -> "Expected '=' in DOT attributes";
            case END -> "Unexpected text after the DOT graph";
            default -> "Unexpected DOT token";
        });
        take();
    }

    String identifier() {
        if (!peek().isIdentifier()) throw error("Expected a DOT identifier");
        var token = take();
        if (token.kind() != Kind.LITERAL || !at(Kind.PLUS)) return token.text();
        var value = new StringBuilder(token.text());
        while (at(Kind.PLUS)) {
            take();
            if (!at(Kind.LITERAL)) throw error("Expected a quoted DOT label after '+'");
            value.append(take().text());
        }
        return value.toString();
    }

    IllegalArgumentException error(String detail) {
        return atOffset(detail, peek().offset());
    }

    private static IllegalArgumentException atOffset(String detail, int at) {
        return new IllegalArgumentException(detail + " at character " + (at + 1) + ".");
    }

    private Token scan() {
        checkCanceled.run();
        skipSpaceAndComments();
        int start = offset;
        if (start == text.length()) return new Token(Kind.END, "", offset);
        if (text.startsWith("->", offset)) {
            offset += 2;
            return new Token(Kind.ARROW, "", start);
        }
        if (text.startsWith("--", offset)) throw atOffset("Expected a directed DOT edge", start);
        char ch = text.charAt(offset++);
        Kind punctuation = switch (ch) {
            case '{' -> Kind.BRACE_OPEN;
            case '}' -> Kind.BRACE_CLOSE;
            case '[' -> Kind.BRACKET_OPEN;
            case ']' -> Kind.BRACKET_CLOSE;
            case ':' -> Kind.COLON;
            case '=' -> Kind.EQUALS;
            case ',', ';' -> Kind.SEPARATOR;
            case '+' -> Kind.PLUS;
            default -> null;
        };
        if (punctuation != null) return new Token(punctuation, "", start);
        if (ch == '"') return new Token(Kind.LITERAL, quoted(start), start);
        if (ch == '<') return new Token(Kind.LITERAL, htmlLabel(start), start);
        if (!bare(ch)) throw atOffset("Unexpected DOT character", start);
        while (offset < text.length() && bare(text.charAt(offset))
                && !text.startsWith("->", offset) && !text.startsWith("--", offset)) offset++;
        return new Token(Kind.BARE, text.substring(start, offset), start);
    }

    private void skipSpaceAndComments() {
        while (offset < text.length()) {
            if (Character.isWhitespace(text.charAt(offset))) {
                offset++;
            } else if (text.charAt(offset) == '#' || text.startsWith("//", offset)) {
                while (offset < text.length() && text.charAt(offset) != '\n') offset++;
            } else if (text.startsWith("/*", offset)) {
                int end = text.indexOf("*/", offset + 2);
                if (end < 0) throw atOffset("Unclosed DOT comment", offset);
                offset = end + 2;
            } else {
                return;
            }
        }
    }

    private static boolean bare(char ch) {
        return Character.isLetterOrDigit(ch) || ch == '_' || ch == '.' || ch == '-' || ch >= 128;
    }

    private String quoted(int start) {
        var value = new StringBuilder();
        while (offset < text.length()) {
            char ch = text.charAt(offset++);
            if (ch == '"') return value.toString();
            if (ch != '\\' || offset == text.length()) {
                value.append(ch);
                continue;
            }
            char escaped = text.charAt(offset++);
            if (escaped == '\r' && offset < text.length() && text.charAt(offset) == '\n') offset++;
            if (escaped == '\r' || escaped == '\n') continue;
            value.append(switch (escaped) {
                case 'n', 'l', 'r' -> '\n';
                default -> escaped;
            });
        }
        throw atOffset("Unclosed quoted DOT identifier", start);
    }

    private String htmlLabel(int start) {
        var value = new StringBuilder();
        while (offset < text.length()) {
            char ch = text.charAt(offset++);
            if (ch == '>') {
                return value.toString().replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
            }
            if (ch != '<') {
                value.append(ch);
                continue;
            }
            int tagStart = offset;
            char quote = 0;
            while (offset < text.length()) {
                char tagChar = text.charAt(offset++);
                if (quote != 0) {
                    if (tagChar == quote) quote = 0;
                } else if (tagChar == '"' || tagChar == '\'') {
                    quote = tagChar;
                } else if (tagChar == '>') {
                    if (text.substring(tagStart, offset - 1).strip().matches("(?i)br\\s*/?")) value.append('\n');
                    break;
                }
            }
        }
        throw atOffset("Unclosed DOT HTML label", start);
    }
}
