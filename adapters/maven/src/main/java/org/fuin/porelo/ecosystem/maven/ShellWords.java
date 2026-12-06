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
            if (option.equals("-o")) {
                k++;
            } else if (!option.startsWith("--") && option.indexOf('c') > 0) {
                command = true;
            }
        }
        return command && k < words.size() ? k : -1;
    }
}
