package org.fuin.porelo.ecosystem.pip;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A {@code setup.py} as text, never run: the lists it writes out under a name. */
final class SetupScript {
    private static final String CLOSING = "])}";

    /** A text in quotes and the line it starts on. */
    record Quoted(String text, int line) {}

    private final String text;

    SetupScript(String text) {
        this.text = withoutComments(text);
    }

    /** The texts of the list written as {@code name = [...]} or {@code "name": [...]}. */
    List<Quoted> list(String name) {
        List<Quoted> all = new ArrayList<>();
        Matcher named =
                Pattern.compile("\\b" + name + "[\"']?\\s*[=:]\\s*(?=[\\[(])").matcher(text);
        while (named.find()) {
            all.addAll(quoted(named.end()));
        }
        return all;
    }

    /** Every text in quotes three times, which may hold sections as a {@code setup.cfg} does. */
    List<Quoted> longTexts() {
        List<Quoted> all = new ArrayList<>();
        int at = 0;
        while (at < text.length()) {
            char c = text.charAt(at);
            if (c == '"' || c == '\'') {
                int end = end(text, at);
                if (quotes(text, at) == 3) {
                    all.add(content(at, end));
                }
                at = end;
            } else {
                at++;
            }
        }
        return all;
    }

    // Up to the bracket that closes the one at a place.
    private List<Quoted> quoted(int open) {
        List<Quoted> all = new ArrayList<>();
        int depth = 0;
        int at = open;
        while (at < text.length()) {
            char c = text.charAt(at);
            if (c == '"' || c == '\'') {
                int end = end(text, at);
                all.add(content(at, end));
                at = end;
                continue;
            }
            depth += "[({".indexOf(c) >= 0 ? 1 : CLOSING.indexOf(c) >= 0 ? -1 : 0;
            at++;
            if (depth == 0) {
                return all;
            }
        }
        // One that never closes is no list.
        return List.of();
    }

    private Quoted content(int start, int end) {
        int quotes = quotes(text, start);
        int line = 1 + (int) text.substring(0, start).chars().filter(c -> c == '\n').count();
        return new Quoted(
                text.substring(start + quotes, Math.max(start + quotes, end - quotes)), line);
    }

    private static int quotes(String text, int at) {
        return text.startsWith(String.valueOf(text.charAt(at)).repeat(3), at) ? 3 : 1;
    }

    private static int end(String text, int at) {
        int quotes = quotes(text, at);
        String closing = String.valueOf(text.charAt(at)).repeat(quotes);
        int i = at + quotes;
        while (i < text.length() && !text.startsWith(closing, i)) {
            if (quotes == 1 && text.charAt(i) == '\n') {
                return i;
            }
            i += text.charAt(i) == '\\' ? 2 : 1;
        }
        return Math.min(i + quotes, text.length());
    }

    // The lines stay, so a place still names its line.
    private static String withoutComments(String text) {
        StringBuilder all = new StringBuilder();
        int at = 0;
        while (at < text.length()) {
            char c = text.charAt(at);
            int end = at + 1;
            if (c == '#') {
                int line = text.indexOf('\n', at);
                at = line < 0 ? text.length() : line;
                continue;
            }
            if (c == '"' || c == '\'') {
                end = end(text, at);
            }
            all.append(text, at, end);
            at = end;
        }
        return all.toString();
    }
}
