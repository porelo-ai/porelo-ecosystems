package org.fuin.porelo.ecosystem.gradle;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.jspecify.annotations.Nullable;
import org.tomlj.Toml;
import org.tomlj.TomlParseResult;
import org.tomlj.TomlTable;

/** The versions and the plugins' ids of a version catalog, by the names scripts use. */
final class Catalog {
    /** A value of the catalog and the line it stands on. */
    record Entry(String value, int line) {}

    /** Where a build keeps its catalog. */
    static final String FILE = "gradle/libs.versions.toml";

    private final Path file;
    private final Map<String, Entry> versions = new HashMap<>();
    private final Map<String, Entry> plugins = new HashMap<>();
    private final boolean broken;

    private Catalog(Path file) {
        this.file = file;
        Optional<String> text = BoundedFile.text(file, BoundedFile.BY_HAND);
        Optional<TomlParseResult> read = text.flatMap(Catalog::parse);
        this.broken =
                BoundedFile.unreadable(file, BoundedFile.BY_HAND)
                        || text.isPresent() && read.filter(r -> !r.hasErrors()).isEmpty();
        read.ifPresent(
                toml -> {
                    take(toml, "versions", versions, Catalog::version);
                    take(toml, "plugins", plugins, Catalog::pluginId);
                });
    }

    /** The catalog of a build's folder, empty when it keeps none. */
    static Catalog of(Path build) {
        return new Catalog(build.resolve(FILE));
    }

    Path file() {
        return file;
    }

    /** Whether the file is there and could not be read whole. */
    boolean broken() {
        return broken;
    }

    /** A version by the name a script gives it. */
    Optional<Entry> version(String accessor) {
        return Optional.ofNullable(versions.get(normalized(accessor)));
    }

    /** A plugin's id by the name a script gives it. */
    Optional<String> plugin(String accessor) {
        return Optional.ofNullable(plugins.get(normalized(accessor))).map(Entry::value);
    }

    private interface Reader {
        @Nullable String read(@Nullable Object value);
    }

    private static Optional<TomlParseResult> parse(String text) {
        try {
            return Optional.of(Toml.parse(text));
        } catch (StackOverflowError e) {
            // The parser descends once for each bracket, which a broken file can repeat.
            return Optional.empty();
        }
    }

    private static void take(TomlTable toml, String table, Map<String, Entry> into, Reader reader) {
        if (!(toml.get(List.of(table)) instanceof TomlTable entries)) {
            return;
        }
        for (String key : entries.keySet()) {
            List<String> path = List.of(key);
            String value = reader.read(entries.get(path));
            var at = entries.inputPositionOf(path);
            if (value != null) {
                into.putIfAbsent(normalized(key), new Entry(value, at == null ? 0 : at.line()));
            }
        }
    }

    private static @Nullable String version(@Nullable Object value) {
        if (value instanceof TomlTable rich) {
            return Stream.of("strictly", "require", "prefer")
                    .map(name -> rich.get(List.of(name)))
                    .filter(String.class::isInstance)
                    .map(String.class::cast)
                    .findFirst()
                    .orElse(null);
        }
        return value instanceof String text ? text : null;
    }

    private static @Nullable String pluginId(@Nullable Object value) {
        Object id = value instanceof TomlTable table ? table.get(List.of("id")) : value;
        // The short form is id:version.
        return id instanceof String text ? text.split(":", 2)[0] : null;
    }

    // A script names java-toolchain and java_toolchain as java.toolchain.
    private static String normalized(String name) {
        return name.replace('-', '.').replace('_', '.');
    }
}
