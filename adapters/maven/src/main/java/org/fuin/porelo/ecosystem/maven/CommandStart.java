package org.fuin.porelo.ecosystem.maven;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.maven.ShellCommand.Shell;

/**
 * Where in a command's words the program it runs is named: past assignments, redirections, reserved
 * words and wrappers such as {@code sudo} or {@code env}, which run the command after them.
 */
final class CommandStart {
    /** What a word is that gives a variable its value. */
    static final Pattern ASSIGNMENT =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*(\\[[^\\]]*])?\\+?=.*", Pattern.DOTALL);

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
    // A redirection, and whether what it names is the next word.
    private static final Pattern REDIRECTION =
            Pattern.compile("(&|\\d*)(<|>|>>|<>|>\\||[<>]&)([^<>|&].*)?", Pattern.DOTALL);

    private CommandStart() {}

    /**
     * Whether a word is a wrapper that runs a program past a function of its name; time does not.
     */
    static boolean runsPastFunctions(String word) {
        return WRAPPERS.containsKey(word) && !word.equals("time");
    }

    /**
     * The place of the program a command runs.
     *
     * @param command the command
     * @param shell the shell that reads it
     * @param reserved called with the place of each word read where a reserved word would count,
     *     the program's own included
     * @return its place among the words, or their number when the command runs none
     */
    static int of(ShellLexer.Command command, Shell shell, IntConsumer reserved) {
        List<String> words = command.words();
        ShellWords shellWords = new ShellWords(shell);
        Map<String, Set<String>> wrappers =
                switch (shell) {
                    case POSIX -> WRAPPERS;
                    case CMD -> CMD_WRAPPERS;
                    case POWERSHELL -> Map.of();
                };
        int i = 0;
        // A POSIX reserved word counts where a command's name stands, after then or do too, but
        // never quoted, nor as what a wrapper such as command or env runs, which is a command of
        // that name.
        boolean counts = shell == Shell.POSIX;
        while (i < words.size()) {
            String word = words.get(i);
            boolean plain = command.plain().get(i);
            if (counts && plain) {
                reserved.accept(i);
            }
            if (ASSIGNMENT.matcher(word).matches() || (plain && KEYWORDS.contains(word))) {
                i++;
                continue;
            }
            var redirection = REDIRECTION.matcher(word);
            if (shell == Shell.POSIX && redirection.matches()) {
                i += redirection.group(3) == null ? 2 : 1;
                continue;
            }
            Set<String> withArgument = wrappers.get(shellWords.name(word));
            if (withArgument == null) {
                break;
            }
            counts = false;
            i++;
            while (i < words.size() && words.get(i).startsWith("-")) {
                String option = words.get(i++);
                if (word.equals("command") && (option.equals("-v") || option.equals("-V"))) {
                    return words.size(); // only says where the command is
                }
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
        return Math.min(i, words.size());
    }
}
