package org.fuin.porelo.ecosystem.maven;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The settings file a step's script passes to Maven, read as the step's shell splits it: commands
 * at its separators, words at unquoted spaces with quotes and escapes taken away, what {@code $(…)}
 * runs as commands of their own, and Maven only where it is the command, never an argument of
 * another one. A {@code cd} moves where the next commands run; the file is answered from where the
 * job's steps start.
 */
final class ShellCommand {
    private static final Set<String> MAVEN = Set.of("mvn", "mvnw", "mvnd");
    private static final Set<String> SHELLS = Set.of("sh", "bash", "dash", "zsh");
    // Commands that move where the next ones run, under the name each stands for.
    private static final Map<String, String> MOVES =
            Map.of("cd", "cd", "pushd", "pushd", "popd", "popd");
    private static final Map<String, String> WINDOWS_MOVES =
            Map.of(
                    "cd", "cd",
                    "chdir", "cd",
                    "sl", "cd",
                    "set-location", "cd",
                    "pushd", "pushd",
                    "push-location", "pushd",
                    "popd", "popd",
                    "pop-location", "popd");
    // Words that open and close a condition or a loop, under which a cd may or may not run.
    private static final Set<String> OPENS =
            Set.of("if", "while", "until", "for", "case", "select");
    private static final Set<String> CLOSES = Set.of("fi", "done", "esac");
    // Words after which the next word is still a command's name.
    private static final Set<String> KEYWORDS =
            Set.of("if", "then", "else", "elif", "do", "while", "until", "!", "{");
    // Commands that run the command after their options, with the options that take an argument.
    private static final Map<String, Set<String>> WRAPPERS =
            Map.of(
                    "sudo", Set.of("-u", "-g", "-C", "-h", "-p"),
                    "exec", Set.of("-a"),
                    "time", Set.of("-f", "-o"),
                    "env", Set.of("-u", "-C", "-S"),
                    "command", Set.of(),
                    "nohup", Set.of(),
                    "timeout", Set.of("-s", "-k"),
                    "xvfb-run", Set.of("-s", "-n", "-f", "-e", "-p", "-w"));
    private static final Map<String, Set<String>> CMD_WRAPPERS = Map.of("call", Set.of());
    // Commands that always succeed, so a command after them and && surely runs.
    private static final Set<List<String>> SUCCEEDS = Set.of(List.of("true"), List.of(":"));
    private static final Pattern ASSIGNMENT =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*=.*", Pattern.DOTALL);
    private static final int MAX_DEPTH = 4;

    /** How a step's shell reads its script. */
    enum Shell {
        /** {@code bash} and {@code sh}, the shell a step runs in unless it names another. */
        POSIX('\\'),
        /** {@code pwsh} and {@code powershell}. */
        POWERSHELL('`'),
        /** {@code cmd}. */
        CMD('^');

        private final char escape;

        Shell(char escape) {
            this.escape = escape;
        }

        /**
         * The character that takes the next one as written, and at a line's end joins the next.
         *
         * @return the character
         */
        char escape() {
            return escape;
        }

        /**
         * The shell a workflow's {@code shell} names.
         *
         * @param written the value as written, null where none is set
         * @return the shell; empty for a script that is no shell's, or a shell not read
         */
        static Optional<Shell> named(@Nullable String written) {
            if (written == null) {
                return Optional.of(POSIX);
            }
            String name = written.strip().split("\\s+", -1)[0].toLowerCase(Locale.ROOT);
            return switch (name) {
                case "bash", "sh" -> Optional.of(POSIX);
                case "pwsh", "powershell" -> Optional.of(POWERSHELL);
                case "cmd" -> Optional.of(CMD);
                default -> Optional.empty();
            };
        }
    }

    /**
     * A settings file a line passes to Maven.
     *
     * @param file the file, from where the job's steps start
     * @param at where in the line the word that names it starts
     */
    record Named(String file, int at) {}

    private final Shell shell;
    private final ShellWords shellWords;
    // Where the commands run, relative to where the steps start; null where that is not known.
    private @Nullable String directory;
    private boolean tooDeep;
    // The directories pushd left, the last on top.
    private List<@Nullable String> pushed = new ArrayList<>();
    // The directories the subshells still open after the lines read so far started in.
    private final List<@Nullable String> subshells = new ArrayList<>();
    // How many PowerShell blocks the lines read so far are in.
    private int braces;
    // How many POSIX conditions and loops the lines read so far are in.
    private int control;
    // How many POSIX brace groups the lines read so far are in; a function's body is one, which
    // runs when the function is called, any number of times or never.
    private int groups;
    private List<Heredoc> heredocs = List.of();

    /**
     * A script that starts in a directory of the workspace.
     *
     * @param directory relative to where the steps start, empty there, null when not known
     * @param shell the shell that runs the script
     */
    ShellCommand(@Nullable String directory, Shell shell) {
        this.directory = directory;
        this.shell = shell;
        this.shellWords = new ShellWords(shell);
    }

    /**
     * A directory as a workflow names it, relative to where the steps start.
     *
     * @param written the directory as written, null for none
     * @param base where it is relative to, null when not known
     * @return the directory; null when it is not known or leaves the workspace
     */
    static @Nullable String directory(@Nullable String written, @Nullable String base) {
        if (written == null) {
            return base;
        }
        if (base == null
                || written.isEmpty()
                || written.indexOf(ShellLexer.UNKNOWN) >= 0
                || written.contains("$")
                || written.startsWith("~")
                || written.startsWith("/")
                || written.contains("\\")) {
            return null;
        }
        Path moved = Path.of(base).resolve(written).normalize();
        return moved.startsWith("..") ? null : moved.toString();
    }

    /**
     * The settings file a line passes to Maven, answered from where the steps start.
     *
     * @param line one logical line of the script, its continuations joined and its comment cut
     * @return the file; empty when no command of the line runs Maven with one, or when it is
     *     relative to a directory not known
     */
    Optional<Named> settingsFile(String line) {
        return settingsFile(line, 0);
    }

    /**
     * Whether a command of the lines read since the last ask was nested too deep to read.
     *
     * @return whether one was, the answer then reset
     */
    boolean tooDeep() {
        boolean was = tooDeep;
        tooDeep = false;
        return was;
    }

    /**
     * The heredocs the line read last opens, in order.
     *
     * @return the heredocs; empty when it opens none
     */
    List<Heredoc> heredocs() {
        return heredocs;
    }

    /**
     * Whether a line goes on in the next one, by the shell's escape at its end.
     *
     * @param line one line without its comment
     * @return whether it goes on
     */
    boolean continues(String line) {
        return !line.isEmpty() && line.charAt(line.length() - 1) == shell.escape();
    }

    /**
     * A line without its comment: from a {@code #} that starts a word outside quotes; {@code cmd}
     * has no such comment.
     *
     * @param line one line
     * @return the line up to its comment
     */
    String withoutComment(String line) {
        if (shell == Shell.CMD) {
            return line;
        }
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quote == '\'') {
                quote = c == '\'' ? 0 : quote;
            } else if (c == shell.escape()) {
                i++;
            } else if (quote == '"') {
                quote = c == '"' ? 0 : quote;
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (shell == Shell.POWERSHELL && line.startsWith("<#", i)) {
                // A block comment's end is no comment of its own; one open past the line stays.
                int end = line.indexOf("#>", i + 2);
                if (end < 0) {
                    return line;
                }
                i = end + 1;
            } else if (c == '#' && (i == 0 || Character.isWhitespace(line.charAt(i - 1)))) {
                return line.substring(0, i);
            }
        }
        return line;
    }

    private Optional<Named> settingsFile(String line, int depth) {
        if (depth > MAX_DEPTH) {
            tooDeep = true;
            return Optional.empty();
        }
        // Only a POSIX shell runs parentheses apart; their directories carry over its lines.
        boolean apartInParens = shell == Shell.POSIX;
        List<@Nullable String> open = depth == 0 ? subshells : new ArrayList<>();
        ShellLexer parse = new ShellLexer(line, shell, open.size(), depth == 0 ? braces : 0);
        if (depth == 0) {
            heredocs = List.copyOf(parse.heredocs());
            braces = parse.braces();
        }
        Optional<Named> first = Optional.empty();
        List<ShellLexer.Command> commands = parse.commands();
        for (int k = 0; k < commands.size(); k++) {
            ShellLexer.Command command = commands.get(k);
            if (apartInParens) {
                enter(open, command.parens());
            }
            // The words are expanded before the command runs, from where it runs.
            for (int s = 0; s < command.substitutions().size(); s++) {
                int at = command.substitutionStarts().get(s);
                Optional<Named> named =
                        apart(command.substitutions().get(s), depth)
                                .map(n -> new Named(n.file(), at));
                first = first.isPresent() ? first : named;
            }
            Optional<Named> named = ofCommand(commands, k, depth);
            first = first.isPresent() ? first : named;
        }
        if (apartInParens) {
            if (depth == 0) {
                enter(open, parse.parens());
            } else if (!open.isEmpty()) {
                directory = open.get(0);
            }
        }
        return first;
    }

    // Opens or closes subshells up to a depth, each closed one back where it started.
    private void enter(List<@Nullable String> open, int parens) {
        while (open.size() < parens) {
            open.add(directory);
        }
        while (open.size() > parens) {
            directory = open.remove(open.size() - 1);
        }
    }

    // A script run by a process of its own: a cd in it does not move the line's commands.
    private Optional<Named> apart(String script, int depth) {
        @Nullable String here = directory;
        List<@Nullable String> pushedHere = new ArrayList<>(pushed);
        int controlHere = control;
        int groupsHere = groups;
        try {
            return settingsFile(script, depth + 1);
        } finally {
            directory = here;
            pushed = pushedHere;
            control = controlHere;
            groups = groupsHere;
        }
    }

    private Optional<Named> ofCommand(List<ShellLexer.Command> commands, int k, int depth) {
        ShellLexer.Command command = commands.get(k);
        List<String> words = command.words();
        Map<String, Set<String>> wrappers =
                switch (shell) {
                    case POSIX -> WRAPPERS;
                    case CMD -> CMD_WRAPPERS;
                    case POWERSHELL -> Map.of();
                };
        int i = 0;
        // A POSIX reserved word counts where a command's name stands, after then or do too, but
        // never as what a wrapper such as command or env runs, which is a command of that name.
        boolean reserved = shell == Shell.POSIX;
        while (i < words.size()) {
            String word = words.get(i);
            if (reserved) {
                count(words, i);
            }
            if (ASSIGNMENT.matcher(word).matches() || KEYWORDS.contains(word)) {
                i++;
                continue;
            }
            Set<String> withArgument = wrappers.get(shellWords.name(word));
            if (withArgument == null) {
                break;
            }
            reserved = false;
            i++;
            while (i < words.size() && words.get(i).startsWith("-")) {
                String option = words.get(i++);
                if (option.equals("--")) {
                    break;
                }
                if (withArgument.contains(option)) {
                    i++;
                }
            }
            if (word.equals("timeout")) {
                i++; // the duration
            }
        }
        if (i >= words.size()) {
            return Optional.empty();
        }
        @Nullable String joined = shellWords.joinedTarget(words.get(i));
        if (joined != null) {
            List<String> targets = new ArrayList<>(List.of(joined));
            targets.addAll(words.subList(i + 1, words.size()));
            move("cd", shellWords.arguments(targets), sure(commands, k, i));
            return Optional.empty();
        }
        String name = shellWords.name(words.get(i));
        @Nullable String move = (shell == Shell.POSIX ? MOVES : WINDOWS_MOVES).get(name);
        if (move != null) {
            move(
                    move,
                    shellWords.arguments(words.subList(i + 1, words.size())),
                    sure(commands, k, i));
            return Optional.empty();
        }
        if (shell == Shell.POSIX && SHELLS.contains(name)) {
            int at = ShellWords.script(words, i + 1);
            return at < 0
                    ? Optional.empty()
                    : apart(words.get(at), depth)
                            .map(n -> new Named(n.file(), command.starts().get(at)));
        }
        if (!MAVEN.contains(name)) {
            return Optional.empty();
        }
        for (int w = i + 1; w < words.size(); w++) {
            String word = words.get(w);
            int at = command.starts().get(w);
            if ((word.equals("-s") || word.equals("--settings")) && w + 1 < words.size()) {
                return fromStart(words.get(w + 1), command.starts().get(w + 1));
            }
            if (word.startsWith("--settings=")) {
                return fromStart(word.substring("--settings=".length()), at);
            }
            // Maven takes the rest of -s joined to it as its value, but -s= as no file here.
            if (word.startsWith("-s") && word.length() > 2 && word.charAt(2) != '=') {
                return fromStart(word.substring(2), at);
            }
        }
        return Optional.empty();
    }

    // Counts what a reserved word at a command's name opens or closes.
    private void count(List<String> words, int i) {
        String word = words.get(i);
        if (OPENS.contains(word)) {
            control++;
        } else if (CLOSES.contains(word)) {
            control = Math.max(0, control - 1);
        } else if (word.equals("{")) {
            groups++;
        } else if (word.equals("}")) {
            groups = Math.max(0, groups - 1);
        } else if (word.equals("function") && words.subList(i + 1, words.size()).contains("{")) {
            // function name { opens the body on its own line, beside the name.
            groups++;
        }
    }

    // Whether a cd surely runs, and in the shell itself: not under a condition, a loop, a brace
    // group or function body, a pipeline or the background, unless what follows it on failure only
    // ends the script.
    private boolean sure(List<ShellLexer.Command> commands, int k, int at) {
        ShellLexer.Command command = commands.get(k);
        // Parentheses of a Windows shell group commands that run in the shell itself, and a
        // PowerShell block may run any number of times.
        if (control > 0
                || groups > 0
                || at > 0
                || (shell != Shell.POSIX && command.parens() > 0)
                || command.braces() > 0) {
            return false;
        }
        String before = command.before();
        for (int j = k; shell == Shell.POSIX && before.equals("&&") && j > 0; j--) {
            ShellLexer.Command previous = commands.get(j - 1);
            if (!SUCCEEDS.contains(previous.words()) || !previous.substitutions().isEmpty()) {
                break;
            }
            before = previous.before();
        }
        ShellLexer.@Nullable Command next = k + 1 < commands.size() ? commands.get(k + 1) : null;
        String after = command.after();
        boolean ends =
                after.equals("||")
                        && next != null
                        && !next.words().isEmpty()
                        && Set.of("exit", "return").contains(next.words().get(0));
        return Set.of("", ";", "(").contains(before)
                && (Set.of("", ";", "&&", ")").contains(after) || ends);
    }

    private void move(String name, List<String> arguments, boolean sure) {
        if (!sure || arguments.size() > 1 || (name.equals("popd") && !arguments.isEmpty())) {
            directory = null;
            pushed.clear();
            return;
        }
        if (name.equals("popd")) {
            directory = pushed.isEmpty() ? null : pushed.remove(pushed.size() - 1);
            return;
        }
        @Nullable String target =
                arguments.isEmpty() || arguments.get(0).equals("-") ? null : arguments.get(0);
        if (name.equals("pushd")) {
            pushed.add(directory);
        }
        directory = target == null ? null : directory(target, directory);
    }

    // A file as Maven, run in the directory, reads it; an absolute one is left as written.
    private Optional<Named> fromStart(String written, int at) {
        String file = shellWords.path(written);
        if (file.startsWith("/")) {
            return Optional.of(new Named(file, at));
        }
        if (directory == null) {
            return Optional.empty();
        }
        return Optional.of(new Named(directory.isEmpty() ? file : directory + "/" + file, at));
    }

    /**
     * Lines a line opens whose lines up to an end are no commands: a heredoc's input, a PowerShell
     * here-string or block comment.
     *
     * @param end the text that ends it
     * @param kind where in a line the end stands
     */
    record Heredoc(String end, Kind kind) {
        /** Where in a line the end of a heredoc stands. */
        enum Kind {
            /** The whole line, as {@code <<} reads it. */
            LINE,
            /** The whole line after leading tabs, as {@code <<-} reads it. */
            TABBED_LINE,
            /** At the line's start, as a here-string ends. */
            LINE_START,
            /** Anywhere in the line, as a block comment ends. */
            WITHIN
        }

        /**
         * Whether a line ends the heredoc.
         *
         * @param line a line after the one that opened it
         * @return whether it is the end
         */
        boolean endsAt(String line) {
            return switch (kind) {
                case LINE -> line.equals(end);
                case TABBED_LINE -> line.replaceFirst("^\\t+", "").equals(end);
                case LINE_START -> line.startsWith(end);
                case WITHIN -> line.contains(end);
            };
        }
    }
}
