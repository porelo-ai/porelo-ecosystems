package org.fuin.porelo.ecosystem.maven;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import org.fuin.porelo.ecosystem.maven.ShellCommand.Shell;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.jspecify.annotations.Nullable;

/**
 * The programs the shell scripts of a checkout run, read from their text and never by running them:
 * the one at the start of each command, and those of the scripts a script runs, each script once.
 */
final class ScriptPrograms {
    private static final int MAX_DEPTH = 4;
    // Wrappers that are programs of a package of their own.
    private static final Set<String> PACKAGED_WRAPPERS = Set.of("sudo", "xvfb-run");
    private static final Set<String> MOVES = Set.of("cd", "pushd", "popd");
    // Programs whose first argument may be a script of their own language.
    static final Set<String> INTERPRETERS =
            Set.of("python3", "python", "node", "perl", "ruby", "php");

    /**
     * A program a script runs.
     *
     * @param name its name
     * @param file the script, relative to the checkout
     * @param line the line of the script
     */
    record Program(String name, String file, int line) {}

    /**
     * What is not read.
     *
     * @param what the script or the command, and why
     * @param failure whether it cannot be read, rather than is not
     */
    record Unread(String what, boolean failure) {}

    /**
     * What one script runs.
     *
     * @param file the script, relative to the checkout
     * @param programs the programs of its commands, in order, each once
     * @param unread what of it is not read
     */
    record Script(String file, List<Program> programs, List<Unread> unread) {}

    // A script to read: a file, or the text a shell is given with -c, which then is not null.
    private record Called(Path file, boolean byShell, @Nullable String text) {
        Called(Path file, boolean byShell) {
            this(file, byShell, null);
        }
    }

    private final Path checkout;
    private final Set<Path> read = new HashSet<>();
    private final Map<Path, Set<String>> functions = new HashMap<>();

    ScriptPrograms(Path checkout) {
        this.checkout = checkout;
    }

    /**
     * What a script the build runs needs, and what the scripts it runs need.
     *
     * @param script the script, a path inside the checkout
     * @param directory where it runs, null where that is not known
     * @param byShell whether a shell is given it, which reads it whatever its first line says
     * @return the scripts not read before, in the order they are run
     */
    List<Script> of(Path script, @Nullable Path directory, boolean byShell) {
        return of(new Called(script, byShell), directory);
    }

    /**
     * What a text needs that the build gives a shell with {@code -c}, and the scripts it runs.
     *
     * @param text the text
     * @param name what the text is called in the answer
     * @param directory where it runs, null where that is not known
     * @return the text and the scripts not read before, in the order they are run
     */
    List<Script> ofText(String text, String name, @Nullable Path directory) {
        return of(new Called(checkout.resolve(name), true, text), directory);
    }

    private List<Script> of(Called first, @Nullable Path directory) {
        List<Script> scripts = new ArrayList<>();
        Deque<Called> waiting = new ArrayDeque<>(List.of(first));
        while (!waiting.isEmpty()) {
            Called next = waiting.remove();
            if (next.text() != null || read.add(next.file())) {
                scripts.add(new Reading(next, directory, waiting).script());
            }
        }
        return scripts;
    }

    /**
     * The file of the checkout a path names.
     *
     * @param written the path as written
     * @param directory where it is relative to
     * @return the file, there or not; empty for a path outside the checkout
     */
    Optional<Path> inCheckout(String written, Path directory) {
        try {
            Path file = directory.resolve(written).normalize();
            return file.startsWith(checkout) ? Optional.of(file) : Optional.empty();
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
    }

    /** A file's name as the person knows it. */
    String name(Path file) {
        return checkout.relativize(file).toString();
    }

    /** One process of a shell: a script and the files it sources, which share their functions. */
    private final class Reading {
        private final Called called;
        private final Path directory;
        private final Deque<Called> waiting;
        private final Map<String, Program> programs = new LinkedHashMap<>();
        private final List<Unread> unread = new ArrayList<>();
        private final Set<String> variables = new LinkedHashSet<>();
        private final Set<String> own = new HashSet<>();
        // Programs run past a function of their name, as command and a path do.
        private final Set<String> pastFunctions = new HashSet<>();
        private Path file;
        private int[] lines = new int[0];
        // Whether a cd came before, after which a relative path is not known.
        private boolean moved;
        // Whether the command read now runs a program past a function of its name.
        private boolean pastFunction;

        Reading(Called called, @Nullable Path directory, Deque<Called> waiting) {
            this.called = called;
            this.directory = directory == null ? checkout : directory;
            this.moved = directory == null;
            this.waiting = waiting;
            this.file = called.file();
        }

        Script script() {
            if (called.text() == null) {
                open(called.byShell());
                functions.put(file, own);
            } else {
                shell(called.text());
            }
            if (!variables.isEmpty()) {
                unread.add(
                        new Unread(
                                name(called.file())
                                        + ", which runs "
                                        + String.join(", ", variables)
                                        + "; what a variable names, or a path after a cd, is not"
                                        + " read",
                                false));
            }
            return new Script(
                    name(called.file()),
                    programs.values().stream()
                            .filter(
                                    p ->
                                            !own.contains(p.name())
                                                    || pastFunctions.contains(p.name()))
                            .toList(),
                    List.copyOf(unread));
        }

        // A file read into the shell itself: its functions and its cd are the script's.
        private void source(Path sourced) {
            if (!read.add(sourced)) {
                own.addAll(functions.getOrDefault(sourced, Set.of()));
                return;
            }
            Path here = file;
            int[] linesHere = lines;
            file = sourced;
            functions.put(sourced, own);
            open(true);
            file = here;
            lines = linesHere;
        }

        private void shell(String script) {
            lines = lineOfEach(script);
            text(script, offset -> lines[Math.min(offset, lines.length - 1)], 0);
        }

        private void open(boolean byShell) {
            if (!Files.isRegularFile(file)) {
                unread.add(new Unread(name(file) + ", which is missing", true));
                return;
            }
            if (!insideByItsLinks(file)) {
                unread.add(
                        new Unread(
                                name(file) + ", which lies outside the checkout, by a link", true));
                return;
            }
            Optional<String> text = BoundedFile.text(file, BoundedFile.BY_HAND);
            if (text.isEmpty()) {
                unread.add(new Unread(name(file) + ", which is too large or cannot be read", true));
                return;
            }
            String script = text.get().replace("\r\n", "\n");
            @Nullable String language = byShell ? "sh" : interpreter(script);
            if (language == null || !ShellCommand.SHELLS.contains(language)) {
                unread.add(
                        new Unread(
                                name(file)
                                        + (language == null
                                                ? ", whose first line names no shell"
                                                : ", a script for " + language)
                                        + ", and what it runs is not read",
                                false));
            }
            if (language != null) {
                program(language, 0);
                if (ShellCommand.SHELLS.contains(language)) {
                    shell(script);
                }
            }
        }

        private void text(String text, IntUnaryOperator line, int depth) {
            if (depth > MAX_DEPTH) {
                unread.add(
                        new Unread(
                                at(line.applyAsInt(0)) + ", a command nested too deep to read",
                                true));
                return;
            }
            Flow flow = new Flow();
            int parens = 0;
            for (int from = 0; from < text.length(); ) {
                ShellLexer parse = new ShellLexer(text, from, Shell.POSIX, parens, 0);
                if (parse.unclosed()) {
                    unread.add(
                            new Unread(
                                    at(line.applyAsInt(from))
                                            + ", where a quote is never closed, and what follows"
                                            + " is not read",
                                    false));
                    return;
                }
                for (ShellLexer.Command command : parse.commands()) {
                    for (ShellLexer.Nested nested : command.substitutions()) {
                        text(nested.text(), k -> line.applyAsInt(nested.at(k)), depth + 1);
                    }
                    command(command, flow, line, depth);
                }
                flow.armEnded |= parse.armEnds();
                parens = parse.parens();
                from = parse.end();
            }
        }

        private void command(
                ShellLexer.Command command, Flow flow, IntUnaryOperator line, int depth) {
            List<String> words = command.words();
            if (words.isEmpty()) {
                return;
            }
            int i = CommandStart.of(command, Shell.POSIX, at -> {});
            if (flow.noCommand(command, i)) {
                return;
            }
            if (i < words.size() && command.after().equals("(") && i == words.size() - 1) {
                own.add(words.get(i)); // name () opens the function's body
                return;
            }
            if (i + 1 < words.size() && words.get(i).equals("function")) {
                own.add(words.get(i + 1));
                // Its body may start on the same line.
                i = words.indexOf("{") + 1;
                if (i == 0) {
                    return;
                }
            }
            boolean past = false;
            for (String wrapper : words.subList(0, i)) {
                past |= CommandStart.runsPastFunctions(wrapper);
                if (PACKAGED_WRAPPERS.contains(wrapper)) {
                    program(wrapper, line.applyAsInt(command.starts().get(0)));
                }
            }
            if (i < words.size()) {
                pastFunction = past || words.get(i).contains("/");
                call(command, i, line, depth);
                pastFunction = false;
            }
        }

        private void call(ShellLexer.Command command, int i, IntUnaryOperator line, int depth) {
            List<String> words = command.words();
            String word = words.get(i);
            int at = line.applyAsInt(command.starts().get(i));
            String name = word.substring(word.lastIndexOf('/') + 1);
            if (MOVES.contains(word)) {
                moved = true;
            } else if (word.equals(".") || word.equals("source")) {
                if (i + 1 < words.size()) {
                    file(words.get(i + 1), at).ifPresent(this::source);
                }
            } else if (ShellCommand.SHELLS.contains(name) && !variable(name)) {
                program(name, at);
                int script = ShellWords.script(words, i + 1);
                int given = ShellWords.file(words, i + 1);
                if (script >= 0) {
                    ShellLexer.Nested nested = command.script(script);
                    text(nested.text(), k -> line.applyAsInt(nested.at(k)), depth + 1);
                } else if (given >= 0) {
                    file(words.get(given), at).ifPresent(f -> waiting.add(new Called(f, true)));
                }
            } else if (ShellPrograms.JDK_AND_MAVEN.contains(name)) {
                return;
            } else if (variable(word) || (word.contains("/") && inCheckoutOrUnknown(word))) {
                file(word, at).ifPresent(f -> waiting.add(new Called(f, false)));
            } else {
                program(name, at);
                int given = ShellWords.fileOfInterpreter(words, i + 1);
                if (INTERPRETERS.contains(name) && given >= 0) {
                    file(words.get(given), at).ifPresent(f -> otherLanguage(f, name, at));
                }
            }
        }

        private void otherLanguage(Path script, String language, int at) {
            if (!Files.isRegularFile(script)) {
                unread.add(new Unread(name(script) + ", which is missing", true));
                return;
            }
            unread.add(
                    new Unread(
                            at(at)
                                    + ", which runs "
                                    + name(script)
                                    + ", a script for "
                                    + language
                                    + ", and what that runs is not read",
                            false));
        }

        private boolean inCheckoutOrUnknown(String word) {
            return (moved && !word.startsWith("/") && !word.startsWith("~"))
                    || inCheckout(word, directory).isPresent();
        }

        // The file of the checkout a word names; empty, and said so, where that is not known.
        private Optional<Path> file(String word, int at) {
            if (variable(word) || (moved && !word.startsWith("/"))) {
                variables.add(
                        word.replace(String.valueOf(ShellLexer.UNKNOWN), "$(…)")
                                + " ("
                                + at(at)
                                + ")");
                return Optional.empty();
            }
            return inCheckout(word, directory);
        }

        private void program(String name, int line) {
            if (!name.isEmpty()
                    && !ShellPrograms.BUILT_IN.contains(name)
                    && !ShellPrograms.ESSENTIAL.contains(name)) {
                if (pastFunction && pastFunctions.add(name)) {
                    // The line named is the one that runs the program, not the function.
                    programs.remove(name);
                }
                programs.putIfAbsent(name, new Program(name, name(file), Math.max(1, line)));
            }
        }

        private String at(int line) {
            return name(file) + ":" + line;
        }
    }

    /** Where in a script's constructs the words at a command's start name no program. */
    private static final class Flow {
        // For each case open, whether its next words are a pattern.
        private final Deque<Boolean> cases = new ArrayDeque<>();
        private boolean armEnded;
        private boolean test;
        // How deep the parentheses are whose words are an array's; 0 for none.
        private int array;
        private boolean arrayBegun;
        private boolean patternEnded;

        // Whether a command's words are no command: a case's head, pattern or end, what [[ … ]]
        // tests, an array's elements.
        boolean noCommand(ShellLexer.Command command, int i) {
            List<String> words = command.words();
            boolean arm = armEnded || command.before().equals(";;");
            armEnded = false;
            // Parentheses opened after an array's first element are a subshell's.
            boolean another = arrayBegun && command.before().equals("(");
            if (array > 0 && command.parens() >= array && !another) {
                arrayBegun = true;
                return true;
            }
            // What follows an array's or a <(…)'s parentheses on its line are more words of its
            // command, unless they are a function's or a pattern's.
            boolean goesOn =
                    command.before().equals(")")
                            && !patternEnded
                            && !ShellPrograms.BUILT_IN.contains(words.get(0));
            patternEnded = false;
            array = 0;
            if (test) {
                test = !words.contains("]]");
                return true;
            }
            if (arm && !cases.isEmpty()) {
                cases.pop();
                cases.push(true);
            }
            String first = i < words.size() ? words.get(i) : "";
            if (!cases.isEmpty() && first.equals("esac")) {
                cases.pop();
                return true;
            }
            if (!cases.isEmpty() && cases.element()) {
                if (command.after().equals(")")) {
                    patternEnded = true;
                    cases.pop();
                    cases.push(false);
                }
                return true;
            }
            if (first.equals("case")) {
                patternEnded = command.after().equals(")");
                cases.push(!patternEnded);
                return true;
            }
            if (first.equals("[[")) {
                test = !words.contains("]]");
                return true;
            }
            String last = words.get(words.size() - 1);
            if (command.after().equals("(")
                    && last.endsWith("=")
                    && CommandStart.ASSIGNMENT.matcher(last).matches()) {
                array = command.parens() + 1;
                arrayBegun = false;
            }
            return goesOn || array > 0;
        }
    }

    private boolean insideByItsLinks(Path file) {
        try {
            return file.toRealPath().startsWith(checkout.toRealPath());
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean variable(String word) {
        return word.indexOf('$') >= 0 || word.indexOf(ShellLexer.UNKNOWN) >= 0;
    }

    // The program a script's first line names; null where it names none.
    private static @Nullable String interpreter(String script) {
        if (!script.startsWith("#!")) {
            return null;
        }
        int end = script.indexOf('\n');
        String line = script.substring(2, end < 0 ? script.length() : end).strip();
        for (String word : line.split("\\s+")) {
            String name = word.substring(word.lastIndexOf('/') + 1);
            // env runs what comes after its options and assignments.
            if (!name.equals("env") && !word.startsWith("-") && word.indexOf('=') < 0) {
                return name.isEmpty() ? null : name;
            }
        }
        return null;
    }

    private static int[] lineOfEach(String script) {
        int[] lines = new int[script.length() + 1];
        int line = 1;
        for (int k = 0; k < script.length(); k++) {
            lines[k] = line;
            line += script.charAt(k) == '\n' ? 1 : 0;
        }
        lines[script.length()] = line;
        return lines;
    }
}
