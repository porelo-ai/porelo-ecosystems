package org.fuin.porelo.ecosystem.pip;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.fuin.porelo.ecosystem.shared.BoundedFile;

/** The {@code pip.conf} files of the person and the machine, as {@code pip install} weighs them. */
final class PipSettings {
    // For pip install its own section goes before the general one, whichever file holds it.
    private static final List<String> SECTIONS = List.of("install", "global");

    /** The machine's, the one that wins first. */
    static final List<Path> MACHINE =
            List.of(Path.of("/etc/pip.conf"), Path.of("/etc/xdg/pip/pip.conf"));

    private final Map<Path, IniFile> files = new LinkedHashMap<>();

    /** One line of a setting and the file it stands in. */
    record Setting(Path file, IniFile.Line line) {}

    /**
     * Reads them.
     *
     * @param files them, the one that wins first
     */
    PipSettings(Reading reading, List<Path> files) {
        for (Path file : files) {
            reading.text(file, BoundedFile.BY_HAND)
                    .ifPresent(text -> this.files.put(file, IniFile.parse(text)));
        }
    }

    /** The person's own files, the one that wins first. */
    static List<Path> ofPerson(Path home) {
        return List.of(home.resolve(".config/pip/pip.conf"), home.resolve(".pip/pip.conf"));
    }

    /** The lines of a setting from the one place that wins; none when no file holds it. */
    List<Setting> value(String name) {
        for (String section : SECTIONS) {
            for (Map.Entry<Path, IniFile> file : files.entrySet()) {
                List<IniFile.Line> lines = file.getValue().value(section, name);
                if (!lines.isEmpty()) {
                    return lines.stream().map(line -> new Setting(file.getKey(), line)).toList();
                }
            }
        }
        return List.of();
    }
}
