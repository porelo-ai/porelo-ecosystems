package org.fuin.porelo.ecosystem.gradle;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A Groovy or Kotlin build script as text, never run: which characters are code, which stand in a
 * string, and which blocks enclose a place. Comments are blank in both forms.
 */
final class Script {
    /** A block in braces, and the one around it, if any. */
    private record Block(int start, int end, int parent) {}

    private static final int LONGEST_HEADER = 400;
    private static final int LONGEST_EXPRESSION = 1000;
    private static final int DEEPEST = 64;
    private static final int NONE = -1;

    private final Path build;
    private final Path file;
    private final String text;
    private final String code;
    private final int[] lineStarts;
    // Each bracket's partner and each place's block, found once, so that no question reads on to
    // the end of a file again and again.
    private final int[] partners;
    private final int[] blockAt;
    private final List<Block> blocks = new ArrayList<>();
    private final Map<Integer, String> headers = new HashMap<>();
    private final Map<Integer, String> own = new HashMap<>();

    /**
     * Reads a script.
     *
     * @param build the folder of the build it belongs to
     * @param file where it stands
     * @param source its text
     */
    Script(Path build, Path file, String source) {
        this.build = build;
        this.file = file;
        char[] withStrings = source.toCharArray();
        char[] codeOnly = source.toCharArray();
        int at = 0;
        while (at < source.length()) {
            char c = source.charAt(at);
            if (source.startsWith("//", at) || source.startsWith("/*", at)) {
                int end = commentEnd(source, at);
                blank(withStrings, at, end);
                blank(codeOnly, at, end);
                at = end;
            } else if (c == '"' || c == '\'') {
                int end = stringEnd(source, at);
                int quotes = quotes(source, at);
                blank(codeOnly, at + quotes, Math.max(at + quotes, end - quotes));
                at = end;
            } else {
                at++;
            }
        }
        this.text = new String(withStrings);
        this.code = new String(codeOnly);
        this.lineStarts = lineStarts(source);
        this.partners = partners(code);
        this.blockAt = new int[code.length()];
        readBlocks();
    }

    Path build() {
        return build;
    }

    Path file() {
        return file;
    }

    /** The script with its comments blank. */
    String text() {
        return text;
    }

    /** Every match of a pattern in the text that starts in code, not inside a string. */
    List<Matcher> find(Pattern pattern) {
        List<Matcher> found = new ArrayList<>();
        int from = 0;
        Matcher matcher = pattern.matcher(text);
        while (from <= text.length() && matcher.find(from)) {
            int start = matcher.start();
            if (start < code.length() && code.charAt(start) == text.charAt(start)) {
                found.add(matcher);
                matcher = pattern.matcher(text);
            }
            // A match that began inside a string must not hide one that begins in it.
            from = start + 1;
        }
        return found;
    }

    int line(int offset) {
        int found = Arrays.binarySearch(lineStarts, offset);
        return found >= 0 ? found + 1 : -found - 1;
    }

    /** The headers of the blocks around a place, the outermost first. */
    List<String> blocksAt(int offset) {
        List<String> all = new ArrayList<>();
        for (int block = blockAt[offset];
                block != NONE && all.size() < DEEPEST;
                block = parent(block)) {
            all.add(header(block));
        }
        return all.reversed();
    }

    /** The innermost block around a place, or a negative number. */
    int block(int offset) {
        return blockAt[offset];
    }

    /** The block around a block, or a negative number. */
    int parent(int block) {
        return blocks.get(block).parent;
    }

    /** What stands before a block, such as {@code repositories}. */
    String header(int block) {
        return headers.computeIfAbsent(block, b -> before(blocks.get(b).start).strip());
    }

    /**
     * The text of the block around a place without the blocks in it, or of the statement where no
     * block is.
     *
     * @param offset the place
     * @param out how many blocks further out
     */
    String own(int offset, int out) {
        int block = blockAt[offset];
        for (int i = 0; i < out && block != NONE; i++) {
            block = parent(block);
        }
        if (block == NONE) {
            return before(offset) + statement(offset);
        }
        return own.computeIfAbsent(block, this::ownText);
    }

    private String ownText(int block) {
        StringBuilder all = new StringBuilder();
        int end = blocks.get(block).end;
        int from = blocks.get(block).start + 1;
        for (int i = from; i < end; i++) {
            if (code.charAt(i) == '{') {
                all.append(text, from, i);
                int close = partners[i];
                i = close == NONE ? end : close;
                from = Math.min(i + 1, end);
            }
        }
        return all.append(text, from, end).toString();
    }

    /** Where the bracket at a place closes, or a negative number where none is or it never does. */
    int close(int open) {
        return open >= 0 && open < partners.length ? partners[open] : NONE;
    }

    /** What a bracket holds, or nothing where none is or it never closes. */
    String inside(int open) {
        int close = close(open);
        return close < 0 ? "" : text.substring(open + 1, close).strip();
    }

    /** A statement from a place on, no longer than a header, since one never closed has no end. */
    String statement(int offset) {
        return text.substring(offset, statementEnd(offset, offset + LONGEST_HEADER));
    }

    /** Where a statement ends that goes on at a place: brackets and a last comma carry it on. */
    int statementEnd(int offset) {
        return statementEnd(offset, code.length());
    }

    private int statementEnd(int offset, int most) {
        char last = ' ';
        int end = Math.min(most, code.length());
        int i = offset;
        while (i < end) {
            char c = code.charAt(i);
            if (";)]}".indexOf(c) >= 0 || c == '\n' && ",=([".indexOf(last) < 0) {
                return i;
            }
            if ("([{".indexOf(c) >= 0 && partners[i] != NONE) {
                i = partners[i];
                last = ')';
            } else if (!Character.isWhitespace(c)) {
                // One that never closes ends with its line, or it would take the rest of the file.
                last = "([{".indexOf(c) >= 0 ? ' ' : c;
            }
            i++;
        }
        return Math.min(i, code.length());
    }

    /** The offset of the next character that is no blank. */
    int next(int offset) {
        int i = offset;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
            i++;
        }
        return i;
    }

    /** The value that begins at a place: a string with its quotes, or the expression to its end. */
    String value(int offset) {
        return text.substring(offset, valueEnd(offset));
    }

    /** Whether code goes on with the value at a place, so that it is only the first part. */
    boolean goesOn(int offset) {
        int next = next(valueEnd(offset));
        return next < code.length()
                && (code.charAt(next) == '+'
                        || code.charAt(next) == '.' && !code.startsWith(".to", next));
    }

    private int valueEnd(int offset) {
        if (offset >= text.length()) {
            return offset;
        }
        if (text.charAt(offset) == '"' || text.charAt(offset) == '\'') {
            return stringEnd(text, offset);
        }
        int depth = 0;
        int i = offset;
        for (; i < Math.min(code.length(), offset + LONGEST_EXPRESSION); i++) {
            char c = code.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')' && --depth < 0) {
                break;
            } else if (depth == 0 && (Character.isWhitespace(c) || ";,{}".indexOf(c) >= 0)) {
                break;
            }
        }
        return i;
    }

    /** The statement up to a place: from the line's or block's start. */
    String before(int offset) {
        return text.substring(statementStart(offset), offset);
    }

    // A block that never closes reaches to the end.
    private void readBlocks() {
        Deque<Integer> open = new ArrayDeque<>();
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '}' && !open.isEmpty()) {
                open.pop();
            }
            blockAt[i] = open.isEmpty() ? NONE : open.peek();
            if (c == '{') {
                int end = partners[i] == NONE ? code.length() : partners[i];
                blocks.add(new Block(i, end, blockAt[i]));
                open.push(blocks.size() - 1);
            }
        }
    }

    // Each kind by itself, so that one bracket too many does not lose the others.
    private static int[] partners(String code) {
        int[] partners = new int[code.length()];
        Arrays.fill(partners, NONE);
        for (String kind : List.of("()", "[]", "{}")) {
            Deque<Integer> open = new ArrayDeque<>();
            for (int i = 0; i < code.length(); i++) {
                if (code.charAt(i) == kind.charAt(0)) {
                    open.push(i);
                } else if (code.charAt(i) == kind.charAt(1) && !open.isEmpty()) {
                    partners[open.pop()] = i;
                }
            }
        }
        return partners;
    }

    private int statementStart(int end) {
        int depth = 0;
        int first = Math.max(0, end - LONGEST_HEADER);
        int i = end - 1;
        for (; i >= first; i--) {
            char c = code.charAt(i);
            if (c == ')') {
                depth++;
            } else if (c == '(') {
                depth--;
            } else if (depth <= 0 && (c == '\n' || c == ';' || c == '{' || c == '}')) {
                break;
            }
        }
        return i + 1;
    }

    private static int[] lineStarts(String source) {
        List<Integer> starts = new ArrayList<>(List.of(0));
        for (int i = source.indexOf('\n'); i >= 0; i = source.indexOf('\n', i + 1)) {
            starts.add(i + 1);
        }
        return starts.stream().mapToInt(Integer::intValue).toArray();
    }

    private static int commentEnd(String source, int at) {
        boolean line = source.charAt(at + 1) == '/';
        int end = source.indexOf(line ? "\n" : "*/", at + 2);
        return end < 0 ? source.length() : line ? end : end + 2;
    }

    private static int quotes(String source, int at) {
        return source.startsWith(String.valueOf(source.charAt(at)).repeat(3), at) ? 3 : 1;
    }

    private static int stringEnd(String source, int at) {
        char quote = source.charAt(at);
        int quotes = quotes(source, at);
        boolean triple = quotes == 3;
        int i = at + quotes;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (c == '\\' && !triple) {
                i += 2;
            } else if (quote == '"' && source.startsWith("${", i)) {
                i = templateEnd(source, i + 2);
            } else if (c == quote && (!triple || quotes(source, i) == 3)) {
                int end = i + quotes;
                // A raw string may end in quotes of its own.
                while (triple && end < source.length() && source.charAt(end) == quote) {
                    end++;
                }
                return end;
            } else if (c == '\n' && !triple) {
                // No string of one line: an apostrophe elsewhere, such as in a slashy pattern.
                return i;
            } else {
                i++;
            }
        }
        return source.length();
    }

    // A string in the braces is passed over without its own templates, so nothing recurses.
    private static int templateEnd(String source, int at) {
        int depth = 1;
        int i = at;
        while (i < source.length() && depth > 0) {
            char c = source.charAt(i);
            if (c == '\n' && depth == 1) {
                // A template that never closes must not hide the rest of the script.
                return i;
            }
            if (c == '"' || c == '\'') {
                int line = source.indexOf('\n', i + 1);
                int end = source.indexOf(c, i + 1);
                i = end < 0 || line >= 0 && line < end ? i + 1 : end + 1;
            } else {
                depth += c == '{' ? 1 : c == '}' ? -1 : 0;
                i++;
            }
        }
        return i;
    }

    // The lines stay, so an offset still names its line.
    private static void blank(char[] into, int from, int to) {
        for (int i = from; i < Math.min(to, into.length); i++) {
            if (into[i] != '\n') {
                into[i] = ' ';
            }
        }
    }
}
