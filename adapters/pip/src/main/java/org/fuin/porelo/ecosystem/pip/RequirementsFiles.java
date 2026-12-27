package org.fuin.porelo.ecosystem.pip;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.Workflows;

/** The addresses a checkout's requirements files name, those files they name in turn too. */
final class RequirementsFiles {
    /** Said of an address that stands whole in a variable. */
    static final String IN_A_VARIABLE = "names an address in a variable, which is not read";

    private static final Pattern OPTION =
            Pattern.compile(
                    "(?:^|\\s)(?:(--index-url|--extra-index-url|--find-links|--requirement"
                            + "|--constraint|--editable)(?:=|\\s+)|(-[ifrce])\\s*)(\\S+)");
    private static final Set<String> INDEX = Set.of("-i", "--index-url", "--extra-index-url");
    private static final Set<String> FILE = Set.of("-r", "--requirement", "-c", "--constraint");

    private static final Set<String> LINKS = Set.of("-f", "--find-links");
    // As pip takes one from the environment, in capitals alone.
    private static final Pattern VARIABLE = Pattern.compile("\\$\\{[A-Z0-9_]+\\}.*");

    private final Reading reading;
    private final List<Named> named = new ArrayList<>();
    private final Set<Path> seen = new LinkedHashSet<>();
    private final Deque<Path> open = new ArrayDeque<>();

    /**
     * An address and where it stands.
     *
     * @param index whether pip asks it as an index
     */
    record Named(WebAddress address, Path file, int line, boolean index) {}

    private RequirementsFiles(Reading reading) {
        this.reading = reading;
    }

    static List<Named> addresses(Reading reading) {
        RequirementsFiles files = new RequirementsFiles(reading);
        Path checkout = reading.checkout();
        files.list(checkout, "*requirements*.txt");
        files.list(checkout.resolve("requirements"), "*.txt");
        while (!files.open.isEmpty()) {
            files.read(files.open.remove());
        }
        return files.named;
    }

    private void list(Path folder, String glob) {
        if (!Files.isDirectory(folder)) {
            return;
        }
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> found = Files.newDirectoryStream(folder, glob)) {
            found.forEach(files::add);
        } catch (IOException | DirectoryIteratorException e) {
            reading.hidden(folder, 0, "could not be listed, so its requirements are not known");
        }
        files.sort(Comparator.naturalOrder());
        files.forEach(this::follow);
    }

    private boolean follows(Path from, String name) {
        try {
            Path file = from.resolveSibling(name);
            follow(file);
            return Files.isRegularFile(file) && Workflows.inCheckout(reading.checkout(), file);
        } catch (InvalidPathException e) {
            return false;
        }
    }

    private void follow(Path file) {
        if (Workflows.inCheckout(reading.checkout(), file) && seen.add(file.normalize())) {
            open.add(file.normalize());
        }
    }

    // As pip reads it: a line ending in a backslash goes on, and then comments are cut.
    private void read(Path file) {
        List<String> lines = reading.text(file, BoundedFile.BY_HAND).orElse("").lines().toList();
        StringBuilder whole = new StringBuilder();
        int start = 0;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            start = whole.isEmpty() ? i + 1 : start;
            boolean goesOn = line.endsWith("\\") && !line.stripLeading().startsWith("#");
            whole.append(goesOn ? line.substring(0, line.length() - 1) + " " : line);
            if (!goesOn || i == lines.size() - 1) {
                line(file, start, withoutComment(whole));
                whole.setLength(0);
            }
        }
    }

    // A # begins one at the start or behind a blank; elsewhere it is part of an address.
    private static String withoutComment(CharSequence line) {
        for (int i = 0; i < line.length(); i++) {
            if (line.charAt(i) == '#' && (i == 0 || Character.isWhitespace(line.charAt(i - 1)))) {
                return line.subSequence(0, i).toString().strip();
            }
        }
        return line.toString().strip();
    }

    private void line(Path file, int line, String text) {
        if (!text.startsWith("-")) {
            add(file, line, text, false);
            return;
        }
        Matcher option = OPTION.matcher(text);
        while (option.find()) {
            String name = option.group(1) == null ? option.group(2) : option.group(1);
            String value = option.group(3).replaceAll("^[\"']|[\"']$", "");
            if (FILE.contains(name) && !value.contains("://")) {
                if (!follows(file, value)) {
                    reading.hidden(
                            file,
                            line,
                            "names a requirements file that is not in the checkout, so what it asks"
                                    + " is not known");
                }
            } else {
                boolean index = INDEX.contains(name);
                if ((index || LINKS.contains(name))
                        && VARIABLE.matcher(value).matches()
                        && WebAddress.in(value).isEmpty()) {
                    reading.hidden(file, line, IN_A_VARIABLE);
                }
                add(file, line, value, index);
            }
        }
    }

    private void add(Path file, int line, String text, boolean index) {
        WebAddress.in(text).forEach(one -> named.add(new Named(one, file, line, index)));
    }
}
