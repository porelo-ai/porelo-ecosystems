package org.fuin.porelo.ecosystem.pip;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A {@code setup.cfg}, {@code pip.conf} or {@code tox.ini} as Python's {@code configparser} reads
 * it: a value goes on in the lines indented deeper than its name.
 */
final class IniFile {
    /** A line of a value, without the blanks around it. */
    record Line(String text, int number) {}

    private final Map<String, Map<String, List<Line>>> sections = new LinkedHashMap<>();

    private IniFile() {}

    static IniFile parse(String text) {
        IniFile file = new IniFile();
        List<String> lines = text.lines().toList();
        String section = "";
        int indent = 0;
        // Empty and added to nothing until a name is met.
        List<Line> value = new ArrayList<>();
        boolean open = false;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).strip();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) {
                continue;
            }
            int blanks = lines.get(i).indexOf(line);
            if (open && blanks > indent) {
                value.add(new Line(line, i + 1));
                continue;
            }
            open = false;
            int end = line.indexOf(']');
            int at = delimiter(line);
            if (line.startsWith("[") && end > 0) {
                section = line.substring(1, end);
                file.sections.computeIfAbsent(section, name -> new HashMap<>());
            } else if (at > 0) {
                open = true;
                indent = blanks;
                value = new ArrayList<>();
                String first = line.substring(at + 1).strip();
                if (!first.isEmpty()) {
                    value.add(new Line(first, i + 1));
                }
                file.sections
                        .computeIfAbsent(section, name -> new HashMap<>())
                        .put(normal(line.substring(0, at)), value);
            }
        }
        return file;
    }

    /** The lines of a value that hold something; none when it is not there. */
    List<Line> value(String section, String name) {
        return List.copyOf(
                sections.getOrDefault(section, Map.of()).getOrDefault(normal(name), List.of()));
    }

    /** The lines of every value in a section. */
    List<Line> values(String section) {
        return sections.getOrDefault(section, Map.of()).values().stream()
                .flatMap(List::stream)
                .sorted(Comparator.comparingInt(Line::number))
                .toList();
    }

    /** The names of the sections, in the file's order. */
    List<String> sections() {
        return List.copyOf(sections.keySet());
    }

    boolean holds(String section) {
        return sections.containsKey(section);
    }

    private static int delimiter(String line) {
        int equals = line.indexOf('=');
        int colon = line.indexOf(':');
        return equals < 0 || colon >= 0 && colon < equals ? colon : equals;
    }

    // pip and setuptools both take index_url for index-url.
    private static String normal(String name) {
        return name.strip().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
