package org.fuin.porelo.ecosystem.maven;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.maven.ShellCommand.Shell;
import org.jspecify.annotations.Nullable;

/** How a shell reads one word of a command: a command's name, a path, a cd's target. */
final class ShellWords {
    private static final Pattern WINDOWS_EXECUTABLE = Pattern.compile("\\.(cmd|bat|exe)$");

    // -c, -m, -e, -n, -p and -r, alone or last of several, and a dash for the standard input.
    private static final Pattern TEXT_GIVEN =
            Pattern.compile("-|-[A-Za-z]*[cmenpr]|--(eval|print)");

    private final Shell shell;

    ShellWords(Shell shell) {
        this.shell = shell;
    }

    // A command's name as the shell finds it: Windows shells ignore case and the extension.
    String name(String word) {
        if (shell == Shell.POSIX) {
            int slash = word.lastIndexOf('/');
            return slash < 0 ? word : word.substring(slash + 1);
        }
        int slash = Math.max(word.lastIndexOf('/'), word.lastIndexOf('\\'));
        String name = (slash < 0 ? word : word.substring(slash + 1)).toLowerCase(Locale.ROOT);
        return WINDOWS_EXECUTABLE.matcher(name).replaceFirst("");
    }

    // The arguments of a cd, without the options that only say how to name its target.
    List<String> arguments(List<String> words) {
        List<String> arguments = new ArrayList<>();
        for (String word : words) {
            String option = word.toLowerCase(Locale.ROOT);
            boolean naming =
                    switch (shell) {
                        case CMD -> option.equals("/d");
                        case POWERSHELL -> option.equals("-path") || option.equals("-literalpath");
                        case POSIX -> false;
                    };
            if (!naming) {
                arguments.add(path(word));
            }
        }
        return arguments;
    }

    // A path as written, with the separator Windows shells also take.
    String path(String word) {
        if (shell == Shell.POSIX) {
            return word;
        }
        // A drive, or a provider such as env:, is no place in the workspace.
        return word.indexOf(':') >= 0
                ? String.valueOf(ShellLexer.UNKNOWN)
                : word.replace('\\', '/');
    }

    // The target of a cd a Windows shell takes joined to its name, as in cd.. or cd\; null for
    // any other word.
    @Nullable String joinedTarget(String word) {
        List<String> names =
                switch (shell) {
                    case CMD -> List.of("chdir", "cd");
                    case POWERSHELL -> List.of("cd", "sl");
                    case POSIX -> List.of();
                };
        for (String name : names) {
            if (word.length() > name.length()
                    && word.regionMatches(true, 0, name, 0, name.length())
                    && "./\\".indexOf(word.charAt(name.length())) >= 0) {
                return word.substring(name.length());
            }
        }
        return null;
    }

    // The word of the script a shell is given with -c, alone or among other short options as in
    // -ec; -1 for none.
    static int script(List<String> words, int from) {
        boolean command = false;
        int k = from;
        while (k < words.size() && words.get(k).startsWith("-")) {
            String option = words.get(k++);
            if (option.equals("--")) {
                break;
            }
            if (!option.startsWith("--")) {
                command |= option.indexOf('c') > 0;
                k += takesName(option) ? 1 : 0;
            }
        }
        return command && k < words.size() ? k : -1;
    }

    // The word of the script file a shell is given, its first that is no option; -1 for none.
    static int file(List<String> words, int from) {
        for (int k = from; k < words.size(); k++) {
            String word = words.get(k);
            if (word.startsWith("<") || word.startsWith(">") || word.equals("-s")) {
                return -1; // it reads its standard input
            }
            if (!word.startsWith("-") && !word.startsWith("+")) {
                return k;
            }
            k += takesName(word) ? 1 : 0;
        }
        return -1;
    }

    // The word of the script file python3, node or another interpreter is given; -1 where it runs a
    // module or a text of its command line.
    static int fileOfInterpreter(List<String> words, int from) {
        for (int k = from; k < words.size(); k++) {
            String word = words.get(k);
            if (word.startsWith("<")
                    || word.startsWith(">")
                    || TEXT_GIVEN.matcher(word).matches()) {
                return -1;
            }
            if (word.equals("-W") || word.equals("-X")) {
                k++;
            } else if (!word.startsWith("-")) {
                return k;
            }
        }
        return -1;
    }

    // Whether a shell's short options end with -o or -O, whose name is the next word, as -euo does.
    private static boolean takesName(String option) {
        return !option.startsWith("--") && (option.indexOf('o') > 0 || option.indexOf('O') > 0);
    }
}
