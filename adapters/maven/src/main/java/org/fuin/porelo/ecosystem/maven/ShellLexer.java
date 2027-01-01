package org.fuin.porelo.ecosystem.maven;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.maven.ShellCommand.Heredoc;
import org.fuin.porelo.ecosystem.maven.ShellCommand.Shell;

/**
 * One pass over a script from where a line starts to where the shell ends it, past line ends that
 * are escaped or stand in quotes, {@code $(…)} or a heredoc: its commands with their words and
 * where they start, what {@code $(…)} runs, and how deep in parentheses and blocks it ends.
 */
final class ShellLexer {
    // What a substitution's output stands in for: unknown, and no file name.
    static final char UNKNOWN = '\0';

    // Words after which a case may stand as the next command.
    private static final Pattern BEFORE_COMMAND =
            Pattern.compile("(^|.*\\W)(do|then|else)", Pattern.DOTALL);

    // A command, where its words start in the script, whether each is written without a quote or
    // an escape, what comes before and after it, and how deep in parentheses it runs.
    record Command(
            List<String> words,
            List<Integer> starts,
            List<int[]> origins,
            List<Boolean> plain,
            List<Nested> substitutions,
            String before,
            String after,
            int parens,
            int braces) {
        // The script a word holds, as sh -c is given one.
        Nested script(int word) {
            return new Nested(words.get(word), origins.get(word), starts.get(word));
        }
    }

    // A script inside another, where each of its characters stands there, and where it starts.
    record Nested(String text, int[] origin, int start) {
        int at(int offset) {
            return offset < origin.length ? origin[offset] : start;
        }
    }

    private final String line;
    private final Shell shell;
    private final List<Command> commands = new ArrayList<>();
    private final List<Heredoc> heredocs = new ArrayList<>();
    private List<String> words = new ArrayList<>();
    private List<Integer> starts = new ArrayList<>();
    private List<int[]> origins = new ArrayList<>();
    private List<Boolean> plain = new ArrayList<>();
    private List<Nested> substitutions = new ArrayList<>();
    private final StringBuilder word = new StringBuilder();
    private int[] origin = new int[16];
    private boolean quoted;
    private boolean inWord;
    private int start;
    private String before = "";
    private int parens;
    private int braces;
    private int heredoc; // 0, or 1 for << and 2 for <<- waiting for the end's word
    private boolean unclosed;
    private boolean armEnds;
    private boolean parensUnclosed;
    private int i;

    ShellLexer(String script, int from, Shell shell, int parens, int braces) {
        this.line = script;
        this.i = from;
        this.shell = shell;
        this.parens = parens;
        this.braces = braces;
        while (i < line.length()) {
            char c = line.charAt(i);
            boolean atCommand = !inWord && words.isEmpty();
            if (c == '\n') {
                break;
            } else if (Character.isWhitespace(c)) {
                endWord();
                i++;
            } else if (shell == Shell.CMD && atCommand && remark()) {
                i = lineEnd(i);
            } else if (shell == Shell.CMD && atCommand && c == '@') {
                i++; // only keeps the command from being echoed
            } else if (shell != Shell.CMD && c == '#' && !inWord) {
                i = lineEnd(i);
            } else if (shell == Shell.POWERSHELL && !inWord && line.startsWith("<#", i)) {
                int end = line.indexOf("#>", i + 2);
                i = end < 0 ? line.length() : end + 2;
            } else if (shell == Shell.POWERSHELL && hereString()) {
                i = lineEnd(i);
            } else if (shell == Shell.POSIX
                    && !inWord
                    && line.startsWith("((", i)
                    && arithmetic()) {
                word.setLength(0);
                inWord = false;
            } else if (separator(c)) {
                String op =
                        line.startsWith("&&", i) || line.startsWith("||", i)
                                ? line.substring(i, i + 2)
                                : line.startsWith(";;", i) ? ";;" : String.valueOf(c);
                i += op.length();
                endCommand(op);
                armEnds = op.equals(";;");
                if (op.equals("{")) {
                    this.braces++;
                } else if (op.equals("}")) {
                    this.braces = Math.max(0, this.braces - 1);
                } else if (op.equals("(")) {
                    this.parens++;
                } else if (op.equals(")")) {
                    this.parens = Math.max(0, this.parens - 1);
                }
            } else if (shell == Shell.POSIX && line.startsWith("<<<", i)) {
                endWord();
                i += 3;
            } else if (shell == Shell.POSIX && line.startsWith("<<", i)) {
                endWord();
                i += 2;
                heredoc = 1;
                if (i < line.length() && line.charAt(i) == '-') {
                    heredoc = 2;
                    i++;
                }
            } else {
                if (!inWord) {
                    start = i;
                }
                wordPart(c);
            }
        }
        boolean arm = armEnds && !inWord && words.isEmpty() && substitutions.isEmpty();
        endCommand("");
        armEnds = arm;
        i = i < line.length() ? skip(i + 1, heredocs) : line.length();
    }

    /** The commands of the line, in order. */
    List<Command> commands() {
        return commands;
    }

    /** Where in the script the next line starts, past the input of the line's heredocs. */
    int end() {
        return i;
    }

    /**
     * Whether a quote or a {@code $(} of the line is never closed, so its commands are not known.
     */
    boolean unclosed() {
        return unclosed;
    }

    /** Whether the line ends after the {@code ;;} of a case's arm. */
    boolean armEnds() {
        return armEnds;
    }

    /** How deep in parentheses the line ends. */
    int parens() {
        return parens;
    }

    /** How many PowerShell blocks are open where the line ends. */
    int braces() {
        return braces;
    }

    private boolean separator(char c) {
        // The & of 2>&1 and of &> belongs to a redirection.
        boolean redirects =
                c == '&'
                        && ((inWord && i > 0 && "<>".indexOf(line.charAt(i - 1)) >= 0)
                                || (shell == Shell.POSIX && line.startsWith("&>", i)));
        return (c == ';' && shell != Shell.CMD)
                || (c == '&' && !redirects)
                || c == '|'
                || c == '('
                || c == ')'
                || (shell == Shell.POWERSHELL && (c == '{' || c == '}'));
    }

    private void wordPart(char c) {
        if (shell == Shell.POWERSHELL && line.startsWith("${", i)) {
            // A variable named in braces, no block.
            int end = line.indexOf('}', i);
            i = end < 0 ? line.length() : end + 1;
            append(UNKNOWN);
        } else if (c == shell.escape() && i + 1 < line.length() && line.charAt(i + 1) == '\n') {
            // The line goes on in the next; PowerShell alone ends a word there.
            if (shell == Shell.POWERSHELL) {
                endWord();
            }
            i += 2;
        } else if (c == shell.escape()) {
            quoted = true;
            if (i + 1 < line.length()) {
                append(line.charAt(i + 1));
            }
            i = Math.min(line.length(), i + 2);
        } else if (shell == Shell.POSIX && line.startsWith("$'", i)) {
            escapedQuoted();
        } else if (shell == Shell.POSIX && line.startsWith("${", i)) {
            parameter(false);
        } else if (c == '\'' && shell != Shell.CMD) {
            singleQuoted();
        } else if (c == '"') {
            i++;
            doubleQuoted();
        } else if (shell == Shell.CMD && c == '%') {
            append(UNKNOWN); // a variable, expanded before the command runs
            i++;
        } else if (!substitution()) {
            append(c);
            i++;
        }
    }

    // A REM or :: at a command's start makes the rest of the line a comment.
    private boolean remark() {
        int after = i + 3;
        return line.startsWith("::", i)
                || (line.regionMatches(true, i, "rem", 0, 3)
                        && (after == line.length() || Character.isWhitespace(line.charAt(after))));
    }

    // A here-string opened at i, the last on the line: its lines are text, no commands.
    private boolean hereString() {
        if (!(line.startsWith("@'", i) || line.startsWith("@\"", i))) {
            return false;
        }
        // Read up to the first other character only, so a long line is read once.
        for (int j = i + 2; j < line.length() && line.charAt(j) != '\n'; j++) {
            if (!Character.isWhitespace(line.charAt(j))) {
                return false;
            }
        }
        if (!inWord) {
            start = i;
        }
        heredocs.add(new Heredoc(line.charAt(i + 1) + "@", Heredoc.Kind.LINE_START));
        append(UNKNOWN);
        return true;
    }

    private int lineEnd(int from) {
        int end = line.indexOf('\n', from);
        return end < 0 ? line.length() : end;
    }

    // Past the lines that heredocs opened before a line's start take as their input.
    private int skip(int from, List<Heredoc> opened) {
        int at = from;
        for (Heredoc each : opened) {
            boolean ended = false;
            while (!ended && at < line.length()) {
                int end = lineEnd(at);
                ended = each.endsAt(line.substring(at, end));
                at = Math.min(line.length(), end + 1);
            }
        }
        return at;
    }

    // The $'…' of bash, in which a backslash escapes a quote too.
    private void escapedQuoted() {
        inWord = true;
        quoted = true;
        i += 2;
        while (i < line.length() && line.charAt(i) != '\'') {
            i += line.charAt(i) == '\\' && i + 1 < line.length() ? 1 : 0;
            append(line.charAt(i));
            i++;
        }
        unclosed |= i >= line.length();
        i++;
    }

    // A ${…} at i, one word with the blanks, quotes and separators in it, kept as written.
    private void parameter(boolean inQuotes) {
        int end = closing(i + 2, inQuotes ? '[' : '{');
        unclosed |= end >= line.length();
        while (i < end) {
            if (line.charAt(i) == '\\' && i + 1 < end) {
                append(line.charAt(i + 1));
                i += 2;
            } else if (!substitution()) {
                append(line.charAt(i));
                i++;
            }
        }
        if (i < line.length()) {
            append('}');
        }
        i++;
    }

    // A ((…)) at i, which computes and runs only what a $(…) in it runs; false for two subshells.
    private boolean arithmetic() {
        if (parensUnclosed) {
            return false;
        }
        int end = closing(i + 1, '+');
        // One never closed is not looked for again, so a long line of them is read once.
        parensUnclosed = end >= line.length();
        if (parensUnclosed || closing(i + 2, '+') != end - 1) {
            return false;
        }
        compute(i + 2, end);
        return true;
    }

    // Reads an expression up to its last parenthesis for what runs in it.
    private void compute(int from, int end) {
        i = from;
        while (i < end) {
            if (!substitution()) {
                i++;
            }
        }
        i = end + 1;
    }

    private void singleQuoted() {
        inWord = true;
        quoted = true;
        int j = i + 1;
        while (j < line.length()) {
            char c = line.charAt(j);
            if (c == '\'') {
                // PowerShell writes a quote inside single quotes as two.
                if (shell == Shell.POWERSHELL
                        && j + 1 < line.length()
                        && line.charAt(j + 1) == '\'') {
                    append('\'', j);
                    j += 2;
                    continue;
                }
                break;
            }
            append(c, j);
            j++;
        }
        unclosed |= j >= line.length();
        i = j + 1;
    }

    private void doubleQuoted() {
        inWord = true;
        quoted = true;
        while (i < line.length()) {
            char c = line.charAt(i);
            boolean hasNext = i + 1 < line.length();
            if (c == '\n' && shell == Shell.CMD) {
                return; // which ends a quote at the line's end
            }
            if (c == '"') {
                if (shell == Shell.POWERSHELL && hasNext && line.charAt(i + 1) == '"') {
                    append('"');
                    i += 2;
                    continue;
                }
                i++;
                return;
            }
            if (shell == Shell.POSIX && line.startsWith("\\\n", i)) {
                i += 2;
            } else if (shell == Shell.POSIX
                    && c == '\\'
                    && hasNext
                    && "\"\\$`".indexOf(line.charAt(i + 1)) >= 0) {
                append(line.charAt(i + 1));
                i += 2;
            } else if (shell == Shell.POWERSHELL && c == '`' && hasNext) {
                append(line.charAt(i + 1));
                i += 2;
            } else if (shell == Shell.CMD && c == '%') {
                append(UNKNOWN);
                i++;
            } else if (shell == Shell.POSIX && line.startsWith("${", i)) {
                parameter(true);
            } else if (!substitution()) {
                append(c);
                i++;
            }
        }
        unclosed |= shell != Shell.CMD;
    }

    // A $(…), or in a POSIX shell `…`, at i: what it runs is a command of its own, its
    // output unknown.
    private boolean substitution() {
        char c = line.charAt(i);
        int at = i;
        if (c == '`' && shell == Shell.POSIX) {
            StringBuilder inner = new StringBuilder();
            int[] places = new int[16];
            int j = i + 1;
            while (j < line.length() && line.charAt(j) != '`') {
                if (line.charAt(j) == '\\'
                        && j + 1 < line.length()
                        && "$`\\".indexOf(line.charAt(j + 1)) >= 0) {
                    j++;
                }
                places = room(places, inner.length());
                places[inner.length()] = j;
                inner.append(line.charAt(j++));
            }
            unclosed |= j >= line.length();
            substitutions.add(
                    new Nested(inner.toString(), Arrays.copyOf(places, inner.length()), at));
            i = j + 1;
        } else if (c == '$'
                && shell != Shell.CMD
                && i + 1 < line.length()
                && line.charAt(i + 1) == '(') {
            boolean computes = shell == Shell.POSIX && line.startsWith("$((", i);
            int end = closing(i + 2, computes ? '+' : '(');
            unclosed |= end >= line.length();
            if (computes && end < line.length() && line.charAt(end - 1) == ')') {
                compute(i + 3, end);
            } else {
                int[] places = new int[end - i - 2];
                Arrays.setAll(places, k -> at + 2 + k);
                substitutions.add(new Nested(line.substring(i + 2, end), places, at));
                i = end + 1;
            }
        } else {
            return false;
        }
        append(UNKNOWN, at);
        return true;
    }

    // The end of what opened just before from, past quotes, comments, heredocs and the patterns of
    // a
    // case; the script's length for none. What is open is kept in a list, never by a call, so no
    // depth of it ends the reading: a parenthesis, one in an expression (+), a quote, a case (c), a
    // ${…}, or one in double quotes ([), where a single quote quotes nothing.
    private int closing(int from, char first) {
        Deque<Character> open = new ArrayDeque<>(List.of(first));
        List<Heredoc> opened = new ArrayList<>();
        int j = from;
        while (j < line.length()) {
            char c = line.charAt(j);
            char in = open.element();
            boolean wordStart = j == from || " \t\n;&|(".indexOf(line.charAt(j - 1)) >= 0;
            if (c == shell.escape()) {
                j += 2;
            } else if (c == '$' && line.startsWith("$(", j)) {
                boolean inner = shell == Shell.POSIX && line.startsWith("$((", j);
                open.push(inner ? '+' : '(');
                j += 2;
            } else if (shell == Shell.POSIX && line.startsWith("${", j)) {
                open.push(in == '"' || in == '[' ? '[' : '{');
                j += 2;
            } else if (c == '}' && (in == '{' || in == '[')) {
                open.pop();
                if (open.isEmpty()) {
                    return j;
                }
                j++;
            } else if (c == '"') {
                if (in == '"') {
                    open.pop();
                } else {
                    open.push('"');
                }
                j++;
            } else if (in == '"' || in == '[') {
                j++;
            } else if (c == '\'') {
                j = closingQuote(j) + 1;
            } else if (in == '{') {
                j++;
            } else if (c == '\n') {
                j = skip(j + 1, opened);
                opened.clear();
            } else if (c == '#' && wordStart && in != '+') {
                j = lineEnd(j);
            } else if (c == '(') {
                open.push(in == '+' ? '+' : '(');
                j++;
            } else if (c == ')' && in != 'c') {
                open.pop();
                if (open.isEmpty()) {
                    return j;
                }
                j++;
            } else if (shell == Shell.POSIX && in != '+' && line.startsWith("<<", j)) {
                j = line.startsWith("<<<", j) ? j + 3 : heredocAt(j + 2, opened);
            } else if (shell == Shell.POSIX && wordStart && in != '+' && word("case", j)) {
                if (atCommand(from, j)) {
                    open.push('c');
                }
                j += 4;
            } else if (in == 'c' && wordStart && word("esac", j)) {
                open.pop();
                j += 4;
            } else {
                j++;
            }
        }
        return line.length();
    }

    private boolean word(String expected, int at) {
        int end = at + expected.length();
        return line.startsWith(expected, at)
                && (end == line.length() || " \t\n;&|()".indexOf(line.charAt(end)) >= 0);
    }

    // Whether a command's name stands at a place, by what comes before it.
    private boolean atCommand(int from, int at) {
        int j = at;
        while (j > from && " \t".indexOf(line.charAt(j - 1)) >= 0) {
            j--;
        }
        return j == from
                || "\n;&|({)".indexOf(line.charAt(j - 1)) >= 0
                || BEFORE_COMMAND.matcher(line.substring(Math.max(from, j - 5), j)).matches();
    }

    // The single quote that closes the one at open, by a backslash in $'…' not the escaped one.
    private int closingQuote(int open) {
        boolean escapes = shell == Shell.POSIX && open > 0 && line.charAt(open - 1) == '$';
        int j = open + 1;
        while (j < line.length() && line.charAt(j) != '\'') {
            j += escapes && line.charAt(j) == '\\' ? 2 : 1;
        }
        return j;
    }

    // Takes in the heredoc whose end is named from a place on, and answers where the name ends.
    private int heredocAt(int from, List<Heredoc> opened) {
        boolean tabbed = from < line.length() && line.charAt(from) == '-';
        int j = tabbed ? from + 1 : from;
        while (j < line.length() && " \t".indexOf(line.charAt(j)) >= 0) {
            j++;
        }
        StringBuilder end = new StringBuilder();
        while (j < line.length() && " \t\n;&|()<>".indexOf(line.charAt(j)) < 0) {
            if ("'\"\\".indexOf(line.charAt(j)) < 0) {
                end.append(line.charAt(j));
            }
            j++;
        }
        opened.add(
                new Heredoc(end.toString(), tabbed ? Heredoc.Kind.TABBED_LINE : Heredoc.Kind.LINE));
        return j;
    }

    private void append(char c) {
        append(c, i);
    }

    private void append(char c, int at) {
        origin = room(origin, word.length());
        origin[word.length()] = at;
        word.append(c);
        inWord = true;
    }

    private static int[] room(int[] places, int used) {
        return used < places.length ? places : Arrays.copyOf(places, used * 2);
    }

    private void endWord() {
        if (inWord) {
            if (heredoc > 0) {
                heredocs.add(
                        new Heredoc(
                                word.toString(),
                                heredoc == 2 ? Heredoc.Kind.TABBED_LINE : Heredoc.Kind.LINE));
                heredoc = 0;
            } else {
                words.add(word.toString());
                starts.add(start);
                origins.add(Arrays.copyOf(origin, word.length()));
                plain.add(!quoted);
            }
            word.setLength(0);
            inWord = false;
            quoted = false;
        }
    }

    private void endCommand(String after) {
        endWord();
        if (!words.isEmpty() || !substitutions.isEmpty()) {
            commands.add(
                    new Command(
                            words,
                            starts,
                            origins,
                            plain,
                            substitutions,
                            before,
                            after,
                            parens,
                            braces));
            words = new ArrayList<>();
            starts = new ArrayList<>();
            origins = new ArrayList<>();
            plain = new ArrayList<>();
            substitutions = new ArrayList<>();
        }
        before = after;
    }
}
