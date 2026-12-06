package org.fuin.porelo.ecosystem.maven;

import java.util.ArrayList;
import java.util.List;
import org.fuin.porelo.ecosystem.maven.ShellCommand.Heredoc;
import org.fuin.porelo.ecosystem.maven.ShellCommand.Shell;

/**
 * One pass over a line as a shell reads it: its commands with their words and where they start,
 * what {@code $(…)} runs, the heredocs it opens, and how deep in parentheses and blocks it ends.
 */
final class ShellLexer {
    // What a substitution's output stands in for: unknown, and no file name.
    static final char UNKNOWN = '\0';

    // A command, where its words start in the line, what comes before and after it, and how deep
    // in parentheses it runs.
    record Command(
            List<String> words,
            List<Integer> starts,
            List<String> substitutions,
            List<Integer> substitutionStarts,
            String before,
            String after,
            int parens,
            int braces) {}

    private final String line;
    private final Shell shell;
    private final List<Command> commands = new ArrayList<>();
    private final List<Heredoc> heredocs = new ArrayList<>();
    private List<String> words = new ArrayList<>();
    private List<Integer> starts = new ArrayList<>();
    private List<String> substitutions = new ArrayList<>();
    private List<Integer> substitutionStarts = new ArrayList<>();
    private final StringBuilder word = new StringBuilder();
    private boolean inWord;
    private int start;
    private String before = "";
    private int parens;
    private int braces;
    private int heredoc; // 0, or 1 for << and 2 for <<- waiting for the end's word
    private int i;

    ShellLexer(String line, Shell shell, int parens, int braces) {
        this.line = line;
        this.shell = shell;
        this.parens = parens;
        this.braces = braces;
        while (i < line.length()) {
            char c = line.charAt(i);
            boolean atCommand = !inWord && words.isEmpty();
            if (Character.isWhitespace(c)) {
                endWord();
                i++;
            } else if (shell == Shell.CMD && atCommand && remark()) {
                break;
            } else if (shell == Shell.CMD && atCommand && c == '@') {
                i++; // only keeps the command from being echoed
            } else if (shell != Shell.CMD && c == '#' && !inWord) {
                break;
            } else if (shell == Shell.POWERSHELL && !inWord && line.startsWith("<#", i)) {
                if (!blockComment()) {
                    break;
                }
            } else if (shell == Shell.POWERSHELL && hereString()) {
                break;
            } else if (separator(c)) {
                String op =
                        line.startsWith("&&", i) || line.startsWith("||", i)
                                ? line.substring(i, i + 2)
                                : line.startsWith(";;", i) ? ";" : String.valueOf(c);
                i += line.startsWith(";;", i) ? 2 : op.length();
                endCommand(op);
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
        endCommand("");
    }

    /** The commands of the line, in order. */
    List<Command> commands() {
        return commands;
    }

    /** The heredocs the line opens, in order. */
    List<Heredoc> heredocs() {
        return heredocs;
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
        return (c == ';' && shell != Shell.CMD)
                || c == '&'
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
        } else if (c == shell.escape()) {
            if (i + 1 < line.length()) {
                append(line.charAt(i + 1));
            }
            i += 2;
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

    // A <# … #> at i: skipped, or false when it goes on past the line.
    private boolean blockComment() {
        int end = line.indexOf("#>", i + 2);
        if (end < 0) {
            heredocs.add(new Heredoc("#>", Heredoc.Kind.WITHIN));
            return false;
        }
        i = end + 2;
        return true;
    }

    // A here-string opened at i, the last on the line: its lines are text, no commands.
    private boolean hereString() {
        if (!(line.startsWith("@'", i) || line.startsWith("@\"", i))) {
            return false;
        }
        // Read up to the first other character only, so a long line is read once.
        for (int j = i + 2; j < line.length(); j++) {
            if (!Character.isWhitespace(line.charAt(j))) {
                return false;
            }
        }
        if (!inWord) {
            start = i;
        }
        heredocs.add(new Heredoc(line.charAt(i + 1) + "@", Heredoc.Kind.LINE_START));
        append(UNKNOWN);
        i = line.length();
        return true;
    }

    private void singleQuoted() {
        inWord = true;
        int j = i + 1;
        while (j < line.length()) {
            char c = line.charAt(j);
            if (c == '\'') {
                // PowerShell writes a quote inside single quotes as two.
                if (shell == Shell.POWERSHELL
                        && j + 1 < line.length()
                        && line.charAt(j + 1) == '\'') {
                    word.append('\'');
                    j += 2;
                    continue;
                }
                break;
            }
            word.append(c);
            j++;
        }
        i = j + 1;
    }

    private void doubleQuoted() {
        inWord = true;
        while (i < line.length()) {
            char c = line.charAt(i);
            boolean hasNext = i + 1 < line.length();
            if (c == '"') {
                if (shell == Shell.POWERSHELL && hasNext && line.charAt(i + 1) == '"') {
                    word.append('"');
                    i += 2;
                    continue;
                }
                i++;
                return;
            }
            if (shell == Shell.POSIX
                    && c == '\\'
                    && hasNext
                    && "\"\\$`".indexOf(line.charAt(i + 1)) >= 0) {
                word.append(line.charAt(i + 1));
                i += 2;
            } else if (shell == Shell.POWERSHELL && c == '`' && hasNext) {
                word.append(line.charAt(i + 1));
                i += 2;
            } else if (shell == Shell.CMD && c == '%') {
                word.append(UNKNOWN);
                i++;
            } else if (!substitution()) {
                word.append(c);
                i++;
            }
        }
    }

    // A $(…), or in a POSIX shell `…`, at i: what it runs is a command of its own, its
    // output unknown.
    private boolean substitution() {
        char c = line.charAt(i);
        int at = i;
        if (c == '`' && shell == Shell.POSIX) {
            StringBuilder inner = new StringBuilder();
            int j = i + 1;
            while (j < line.length() && line.charAt(j) != '`') {
                if (line.charAt(j) == '\\' && j + 1 < line.length()) {
                    j++;
                }
                inner.append(line.charAt(j++));
            }
            substitutions.add(inner.toString());
            i = j + 1;
        } else if (c == '$'
                && shell != Shell.CMD
                && i + 1 < line.length()
                && line.charAt(i + 1) == '(') {
            int end = closing(i + 2);
            substitutions.add(line.substring(i + 2, end));
            i = end + 1;
        } else {
            return false;
        }
        substitutionStarts.add(at);
        append(UNKNOWN);
        return true;
    }

    // The ')' that closes a '(' just before from, past quotes and escapes.
    private int closing(int from) {
        int depth = 1;
        int j = from;
        while (j < line.length()) {
            char c = line.charAt(j);
            if (c == shell.escape()) {
                j += 2;
            } else if (c == '\'' || c == '"') {
                j = closingQuote(j);
            } else if (c == '(') {
                depth++;
                j++;
            } else if (c == ')' && --depth == 0) {
                return j;
            } else {
                j++;
            }
        }
        return line.length();
    }

    private int closingQuote(int open) {
        char quote = line.charAt(open);
        int j = open + 1;
        while (j < line.length() && line.charAt(j) != quote) {
            j += quote == '"' && line.charAt(j) == shell.escape() ? 2 : 1;
        }
        return j + 1;
    }

    private void append(char c) {
        word.append(c);
        inWord = true;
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
            }
            word.setLength(0);
            inWord = false;
        }
    }

    private void endCommand(String after) {
        endWord();
        if (!words.isEmpty() || !substitutions.isEmpty()) {
            commands.add(
                    new Command(
                            words,
                            starts,
                            substitutions,
                            substitutionStarts,
                            before,
                            after,
                            parens,
                            braces));
            words = new ArrayList<>();
            starts = new ArrayList<>();
            substitutions = new ArrayList<>();
            substitutionStarts = new ArrayList<>();
        }
        before = after;
    }
}
