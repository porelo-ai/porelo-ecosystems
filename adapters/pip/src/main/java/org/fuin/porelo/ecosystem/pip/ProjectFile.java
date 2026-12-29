package org.fuin.porelo.ecosystem.pip;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.jspecify.annotations.Nullable;
import org.tomlj.Toml;
import org.tomlj.TomlArray;
import org.tomlj.TomlParseResult;
import org.tomlj.TomlPosition;
import org.tomlj.TomlTable;

/** A TOML file in a checkout, empty where there is none or it is broken. */
final class ProjectFile {
    // Far deeper than any tool's table, and far from what the stack holds.
    private static final int DEEPEST = 50;

    /**
     * A text and where it stands.
     *
     * @param path the names of the tables and the key that lead to it
     */
    record Written(String text, int line, List<String> path) {
        String key() {
            return path.getLast();
        }
    }

    private final Path file;
    private final List<String> lines;
    private final TomlTable toml;

    private ProjectFile(Path file, String text, TomlTable toml) {
        this.file = file;
        this.lines = List.of(text.split("\n", -1));
        this.toml = toml;
    }

    static ProjectFile of(Reading reading, String name) {
        Path file = reading.checkout().resolve(name);
        String text = reading.text(file, BoundedFile.BY_HAND).orElse("");
        try {
            TomlParseResult toml = Toml.parse(text);
            if (!toml.hasErrors()) {
                return new ProjectFile(file, text, toml);
            }
            reading.failed(
                    file,
                    toml.errors().getFirst().position().line(),
                    "is no valid TOML from here on, so nothing in it is known");
        } catch (StackOverflowError e) {
            // The parser goes down once for each level of nesting.
            reading.failed(file, 0, "is nested too deeply to be read, so nothing in it is known");
        }
        return new ProjectFile(file, "", Toml.parse(""));
    }

    Path file() {
        return file;
    }

    boolean holds(String... path) {
        return at(path) != null;
    }

    /** The names in a table; none where it is none. */
    List<String> keys(String... path) {
        return at(path) instanceof TomlTable table ? List.copyOf(table.keySet()) : List.of();
    }

    boolean isTrue(String... path) {
        return Boolean.TRUE.equals(at(path));
    }

    int line(String... path) {
        return holds(path) ? line(toml.inputPositionOf(List.of(path))) : 0;
    }

    Optional<Written> text(String... path) {
        return at(path) instanceof String text
                ? Optional.of(new Written(text, line(path), List.of(path)))
                : Optional.empty();
    }

    /** Every text under a path, those of the tables and arrays in it too. */
    List<Written> texts(String... path) {
        List<Written> found = new ArrayList<>();
        Object value = at(path);
        if (value != null) {
            collect(value, line(path), List.of(path), found);
        }
        return found;
    }

    // Asked step by step: a value that is no table holds nothing below it.
    private @Nullable Object at(String... path) {
        Object value = toml;
        for (String name : path) {
            value = value instanceof TomlTable table ? table.get(List.of(name)) : null;
        }
        return value;
    }

    private void collect(@Nullable Object value, int line, List<String> path, List<Written> found) {
        if (path.size() > DEEPEST) {
            return;
        }
        if (value instanceof String text) {
            found.add(new Written(text, line, path));
        } else if (value instanceof TomlArray array) {
            for (int i = 0; i < array.size(); i++) {
                collect(array.get(i), itemLine(array.inputPositionOf(i)), path, found);
            }
        } else if (value instanceof TomlTable table) {
            for (String key : table.keySet()) {
                List<String> below = new ArrayList<>(path);
                below.add(key);
                List<String> one = List.of(key);
                collect(
                        table.get(one),
                        line(table.inputPositionOf(one)),
                        List.copyOf(below),
                        found);
            }
        }
    }

    // The parser places an item where the one before it ends, line breaks and comments between.
    private int itemLine(TomlPosition position) {
        int line = position.line();
        String text = lines.get(line - 1);
        int columns = Math.min(position.column() - 1, text.codePointCount(0, text.length()));
        String rest = text.substring(text.offsetByCodePoints(0, columns)).strip();
        while ((rest.isEmpty() || rest.startsWith("#")) && line < lines.size()) {
            rest = lines.get(line++).strip();
        }
        return line;
    }

    private static int line(@Nullable TomlPosition position) {
        return position == null ? 0 : position.line();
    }
}
