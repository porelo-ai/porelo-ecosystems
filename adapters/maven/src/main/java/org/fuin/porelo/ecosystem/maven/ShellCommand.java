package org.fuin.porelo.ecosystem.maven;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The settings file a step's script passes to Maven, read as the step's shell splits it: commands
 * at its separators, words at unquoted spaces with quotes and escapes taken away, what {@code $(…)}
 * runs as commands of their own, and Maven only where it is the command, never an argument of
 * another one. A {@code cd} moves where the next commands run; the file is answered from where the
 * job's steps start.
 */
final class ShellCommand {
    static final Set<String> MAVEN = Set.of("mvn", "mvnw", "mvnd");
    static final Set<String> SHELLS = Set.of("sh", "bash", "dash", "zsh");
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
    // Commands that always succeed, so a command after them and && surely runs.
    private static final Set<List<String>> SUCCEEDS = Set.of(List.of("true"), List.of(":"));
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
     * @param at where in the script the word that names it starts
     */
    record Named(String file, int at) {}

    /**
     * One line of a script as the shell ends it, which may span several.
     *
     * @param named the settings files it passes to Maven, in order, from where the steps start;
     *     none for a command that runs Maven without one, or with one relative to a directory not
     *     known
     * @param end where the next line starts
     * @param unclosed whether a quote in it is never closed, so no command of it is read
     */
    record Line(List<Named> named, int end, boolean unclosed) {}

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
     * Reads the line of a script that starts at a place.
     *
     * @param script the script
     * @param from where the line starts, the end of the one read before
     * @return the line
     */
    Line line(String script, int from) {
        ShellLexer parse = new ShellLexer(script, from, shell, subshells.size(), braces);
        if (parse.unclosed()) {
            return new Line(List.of(), script.length(), true);
        }
        braces = parse.braces();
        return new Line(settingsFiles(parse, subshells, 0), parse.end(), false);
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

    private List<Named> settingsFiles(ShellLexer parse, List<@Nullable String> open, int depth) {
        // Only a POSIX shell runs parentheses apart; their directories carry over its lines.
        boolean apartInParens = shell == Shell.POSIX;
        List<Named> named = new ArrayList<>();
        List<ShellLexer.Command> commands = parse.commands();
        for (int k = 0; k < commands.size(); k++) {
            ShellLexer.Command command = commands.get(k);
            if (apartInParens) {
                enter(open, command.parens());
            }
            // The words are expanded before the command runs, from where it runs.
            for (ShellLexer.Nested nested : command.substitutions()) {
                named.addAll(apart(nested, depth));
            }
            named.addAll(ofCommand(commands, k, depth));
        }
        if (apartInParens) {
            enter(open, parse.parens());
        }
        return named;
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
    private List<Named> apart(ShellLexer.Nested script, int depth) {
        if (depth >= MAX_DEPTH) {
            tooDeep = true;
            return List.of();
        }
        @Nullable String here = directory;
        List<@Nullable String> pushedHere = new ArrayList<>(pushed);
        int controlHere = control;
        int groupsHere = groups;
        try {
            List<@Nullable String> open = new ArrayList<>();
            List<Named> named = new ArrayList<>();
            int inBraces = 0;
            for (int at = 0; at < script.text().length(); ) {
                ShellLexer parse = new ShellLexer(script.text(), at, shell, open.size(), inBraces);
                named.addAll(settingsFiles(parse, open, depth + 1));
                inBraces = parse.braces();
                at = parse.end();
            }
            return named.stream().map(n -> new Named(n.file(), script.at(n.at()))).toList();
        } finally {
            directory = here;
            pushed = pushedHere;
            control = controlHere;
            groups = groupsHere;
        }
    }

    private List<Named> ofCommand(List<ShellLexer.Command> commands, int k, int depth) {
        ShellLexer.Command command = commands.get(k);
        List<String> words = command.words();
        int i = CommandStart.of(command, shell, at -> count(words, at));
        if (i >= words.size()) {
            return List.of();
        }
        @Nullable String joined = shellWords.joinedTarget(words.get(i));
        if (joined != null) {
            List<String> targets = new ArrayList<>(List.of(joined));
            targets.addAll(words.subList(i + 1, words.size()));
            move("cd", shellWords.arguments(targets), sure(commands, k, i));
            return List.of();
        }
        String name = shellWords.name(words.get(i));
        @Nullable String move = (shell == Shell.POSIX ? MOVES : WINDOWS_MOVES).get(name);
        if (move != null) {
            move(
                    move,
                    shellWords.arguments(words.subList(i + 1, words.size())),
                    sure(commands, k, i));
            return List.of();
        }
        if (shell == Shell.POSIX && SHELLS.contains(name)) {
            int at = ShellWords.script(words, i + 1);
            return at < 0 ? List.of() : apart(command.script(at), depth);
        }
        if (!MAVEN.contains(name)) {
            return List.of();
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
        return List.of();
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
    private List<Named> fromStart(String written, int at) {
        String file = shellWords.path(written);
        if (file.startsWith("/")) {
            return List.of(new Named(file, at));
        }
        if (directory == null) {
            return List.of();
        }
        return List.of(new Named(directory.isEmpty() ? file : directory + "/" + file, at));
    }

    /**
     * Lines a line opens whose lines up to an end are no commands: a heredoc's input, a PowerShell
     * here-string.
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
            LINE_START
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
            };
        }
    }
}
