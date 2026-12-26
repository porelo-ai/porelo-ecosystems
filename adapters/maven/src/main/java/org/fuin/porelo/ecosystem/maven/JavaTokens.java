package org.fuin.porelo.ecosystem.maven;

import java.util.ArrayList;
import java.util.List;

/** One pass over Java source: its names, string literals and signs, without its comments. */
final class JavaTokens {
    enum Kind {
        NAME,
        STRING,
        SIGN,
        END
    }

    /** One of them: a literal's text is its value, a sign's its one character. */
    record Token(Kind kind, String text, int line) {
        boolean is(String sign) {
            return kind == Kind.SIGN && text.equals(sign);
        }

        boolean names(String name) {
            return kind == Kind.NAME && text.equals(name);
        }
    }

    private static final String BLOCK = "\"\"\"";

    private final String source;
    private final List<Token> tokens = new ArrayList<>();
    private int at;
    private int line = 1;

    private JavaTokens(String source) {
        this.source = source;
    }

    /** Reads a source, however broken it is. */
    static List<Token> of(String source) {
        JavaTokens tokens = new JavaTokens(source);
        while (tokens.at < source.length()) {
            tokens.next();
        }
        return List.copyOf(tokens.tokens);
    }

    private void next() {
        char c = source.charAt(at);
        if (source.startsWith("//", at)) {
            int end = source.indexOf('\n', at);
            to(end < 0 ? source.length() : end);
        } else if (source.startsWith("/*", at)) {
            int end = source.indexOf("*/", at + 2);
            to(end < 0 ? source.length() : end + 2);
        } else if (source.startsWith(BLOCK, at)) {
            literal(BLOCK);
        } else if (c == '"' || c == '\'') {
            literal(String.valueOf(c));
        } else if (Character.isJavaIdentifierStart(c)) {
            int end = at + 1;
            while (end < source.length() && Character.isJavaIdentifierPart(source.charAt(end))) {
                end++;
            }
            tokens.add(new Token(Kind.NAME, source.substring(at, end), line));
            to(end);
        } else {
            if (!Character.isWhitespace(c)) {
                tokens.add(new Token(Kind.SIGN, String.valueOf(c), line));
            }
            to(at + 1);
        }
    }

    // One left open ends with its line, or a text block with the source.
    private void literal(String quote) {
        int start = at + quote.length();
        int end = start;
        while (end < source.length() && !source.startsWith(quote, end)) {
            if (source.charAt(end) == '\n' && !quote.equals(BLOCK)) {
                break;
            }
            end += source.charAt(end) == '\\' ? 2 : 1;
        }
        end = Math.min(end, source.length());
        String written = source.substring(start, end);
        // A character is none of the strings looked for, and yet stands where one might.
        tokens.add(
                quote.equals("'")
                        ? new Token(Kind.SIGN, quote, line)
                        : new Token(Kind.STRING, value(written, quote.equals(BLOCK)), line));
        to(source.startsWith(quote, end) ? end + quote.length() : end);
    }

    private static String value(String written, boolean block) {
        try {
            return (block ? written.stripIndent() : written).translateEscapes();
        } catch (IllegalArgumentException e) {
            return written;
        }
    }

    private void to(int end) {
        for (; at < end; at++) {
            if (source.charAt(at) == '\n') {
                line++;
            }
        }
    }
}
