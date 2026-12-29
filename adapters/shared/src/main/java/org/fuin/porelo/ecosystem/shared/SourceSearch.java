package org.fuin.porelo.ecosystem.shared;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Looks through sources for a sign no build file names, in a fixed order and to a fixed end. */
public final class SourceSearch {
    /** The most files one search reads. */
    public static final int MOST_FILES = 5000;

    /**
     * The first file that holds every pattern.
     *
     * @param file the file
     * @param line the line the last pattern stands on
     */
    public record Found(Path file, int line) {}

    private final Predicate<Path> wanted;
    private final Predicate<Path> passedBy;
    private final Pattern[] patterns;

    /**
     * A search.
     *
     * @param wanted the files read
     * @param passedBy the folders not entered
     * @param patterns what one file must hold, each somewhere in it
     */
    public SourceSearch(Predicate<Path> wanted, Predicate<Path> passedBy, Pattern... patterns) {
        this.wanted = wanted;
        this.passedBy = passedBy;
        this.patterns = patterns.clone();
    }

    /**
     * The files whose path ends so.
     *
     * @param ending the ending, such as {@code .java}
     * @return whether a file is one
     */
    public static Predicate<Path> ending(String ending) {
        return file -> file.toString().endsWith(ending);
    }

    /**
     * Searches folders with all that lies in them. A link is not followed.
     *
     * @param folders the folders, in the order they are searched
     * @return the first file found, or empty when there is none among the first {@link #MOST_FILES}
     */
    public Optional<Found> in(List<Path> folders) {
        int read = 0;
        Deque<Path> open = new ArrayDeque<>(folders);
        while (!open.isEmpty()) {
            Path next = open.pop();
            if (Files.isDirectory(next, LinkOption.NOFOLLOW_LINKS)) {
                if (!passedBy.test(next)) {
                    entries(next).reversed().forEach(open::push);
                }
            } else if (wanted.test(next) && Files.isRegularFile(next, LinkOption.NOFOLLOW_LINKS)) {
                if (++read > MOST_FILES) {
                    return Optional.empty();
                }
                Optional<Found> found = in(next);
                if (found.isPresent()) {
                    return found;
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Looks into one file.
     *
     * @param file the file
     * @return it, or empty when it lacks a pattern or cannot be read
     */
    public Optional<Found> in(Path file) {
        String text = BoundedFile.text(file, BoundedFile.BY_HAND).orElse(null);
        if (text == null) {
            return Optional.empty();
        }
        int at = 0;
        for (Pattern pattern : patterns) {
            Matcher matcher = pattern.matcher(text);
            if (!matcher.find()) {
                return Optional.empty();
            }
            at = matcher.start();
        }
        int line = 1 + (int) text.substring(0, at).chars().filter(c -> c == '\n').count();
        return Optional.of(new Found(file, line));
    }

    private static List<Path> entries(Path folder) {
        List<Path> entries = new ArrayList<>();
        try (DirectoryStream<Path> all = Files.newDirectoryStream(folder)) {
            all.forEach(entries::add);
        } catch (IOException | DirectoryIteratorException e) {
            // What cannot be listed holds no sign a person could be shown.
            return List.of();
        }
        entries.sort(Comparator.naturalOrder());
        return entries;
    }
}
