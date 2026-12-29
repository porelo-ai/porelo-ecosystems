package org.fuin.porelo.ecosystem.npm;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Asked;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.jspecify.annotations.Nullable;
import org.tomlj.Toml;
import org.tomlj.TomlArray;
import org.tomlj.TomlParseResult;
import org.tomlj.TomlPosition;
import org.tomlj.TomlTable;

/** The Node a checkout's {@code mise.toml} names for a developer. */
final class MisePin {
    // In the order mise lets them count.
    private static final List<String> FILES = List.of(".mise.toml", "mise.toml");
    private static final List<String> NAMES = List.of("node", "nodejs");

    private MisePin() {}

    /** The Node the first of the two files names that names one, or that it cannot be read. */
    static Optional<Asked> of(Checkout checkout) {
        return FILES.stream().flatMap(name -> in(checkout, name).stream()).findFirst();
    }

    private static Optional<Asked> in(Checkout checkout, String name) {
        Path file = checkout.file(name);
        if (BoundedFile.unreadable(file, BoundedFile.BY_HAND)) {
            return unknown(checkout, file, 0, name + " is too large or cannot be read");
        }
        String text = BoundedFile.text(file, BoundedFile.BY_HAND).orElse("");
        try {
            TomlParseResult toml = Toml.parse(text);
            if (toml.hasErrors()) {
                return unknown(
                        checkout,
                        file,
                        toml.errors().getFirst().position().line(),
                        name + " is no valid TOML from here on");
            }
            return toml.get(List.of("tools")) instanceof TomlTable tools
                    ? node(checkout, file, name, text, tools)
                    : Optional.empty();
        } catch (StackOverflowError e) {
            // The parser goes down once for each level of nesting.
            return unknown(checkout, file, 0, name + " is nested too deeply to be read");
        }
    }

    // Written as a text, as a table with a version, or as an array whose first is the default.
    private static Optional<Asked> node(
            Checkout checkout, Path file, String name, String text, TomlTable tools) {
        for (String tool : NAMES) {
            List<String> key = List.of(tool);
            Object value = tools.get(key);
            if (value == null) {
                continue;
            }
            int line = line(tools.inputPositionOf(key));
            if (value instanceof TomlArray several) {
                value = several.isEmpty() ? null : several.get(0);
                line = value instanceof String first ? lineOf(first, text, line) : line;
            }
            if (value instanceof TomlTable table) {
                List<String> version = List.of("version");
                value = table.get(version);
                line = value == null ? line : line(table.inputPositionOf(version));
            }
            return value instanceof String asked && !asked.isBlank()
                    ? Optional.of(
                            NodeNeed.asked(
                                    asked, asNvmWrites(asked), checkout.at(file, line), name))
                    : unknown(checkout, file, line, name + " names no version or range");
        }
        return Optional.empty();
    }

    // The parser places an item where the one before it ends, line breaks and comments between.
    private static int lineOf(String item, String text, int from) {
        List<String> lines = text.lines().toList();
        for (int i = from; i <= lines.size(); i++) {
            String line = lines.get(i - 1);
            if (line.contains('"' + item + '"') || line.contains("'" + item + "'")) {
                return i;
            }
        }
        return from;
    }

    private static String asNvmWrites(String version) {
        String plain = version.strip().toLowerCase(Locale.ROOT);
        return plain.equals("lts") ? NodeNeed.NEWEST_LTS : plain.replaceFirst("^lts-", "lts/");
    }

    private static Optional<Asked> unknown(Checkout checkout, Path file, int line, String note) {
        return Optional.of(
                Asked.byNobody(
                        Answers.unknown(
                                Finding.Part.TOOLS, NodeNeed.KEY, checkout.at(file, line), note)));
    }

    private static int line(@Nullable TomlPosition position) {
        return position == null ? 0 : position.line();
    }
}
