package org.fuin.porelo.ecosystem.shared;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

/** A properties file, read with the JDK's own parser, each entry with the line it starts on. */
public final class PropertiesFile {
    private final Properties values;
    private final Map<String, Integer> lines;

    private PropertiesFile(Properties values, Map<String, Integer> lines) {
        this.values = values;
        this.lines = lines;
    }

    /**
     * Reads a file.
     *
     * @param file the file
     * @return it, or empty when it is missing, too large, cannot be read or holds a malformed
     *     escape, which the parser refuses
     */
    public static Optional<PropertiesFile> read(Path file) {
        return BoundedFile.bytes(file, BoundedFile.BY_HAND).flatMap(PropertiesFile::of);
    }

    private static Optional<PropertiesFile> of(byte[] bytes) {
        Properties values = new Properties();
        try {
            // From a stream, as build tools load it, the parser reads ISO-8859-1.
            values.load(new ByteArrayInputStream(bytes));
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
        return Optional.of(
                new PropertiesFile(
                        values,
                        linesOf(new String(bytes, StandardCharsets.ISO_8859_1).lines().toList())));
    }

    /**
     * An entry's value without blanks around it: a value keeps its trailing ones.
     *
     * @param key its key
     * @return it, or empty when there is none or only blanks
     */
    public Optional<String> value(String key) {
        return Optional.ofNullable(values.getProperty(key))
                .map(String::strip)
                .filter(v -> !v.isEmpty());
    }

    /**
     * The keys of the file.
     *
     * @return them, in order
     */
    public Set<String> keys() {
        return new TreeSet<>(values.stringPropertyNames());
    }

    /**
     * The line an entry starts on.
     *
     * @param key its key
     * @return the line, counted from 1, or 0 when there is no such entry
     */
    public int line(String key) {
        return lines.getOrDefault(key, 0);
    }

    // The parser keeps the last entry of a key, so the line is the last one's.
    private static Map<String, Integer> linesOf(List<String> lines) {
        Map<String, Integer> found = new HashMap<>();
        StringBuilder entry = null;
        int start = 0;
        for (int i = 0; i < lines.size(); i++) {
            String text = withoutLeadingBlanks(lines.get(i));
            if (entry == null) {
                if (text.isEmpty() || text.startsWith("#") || text.startsWith("!")) {
                    continue;
                }
                entry = new StringBuilder();
                start = 0;
            }
            boolean goesOn = endsContinued(text);
            String part = goesOn ? text.substring(0, text.length() - 1) : text;
            if (start == 0 && !part.isEmpty()) {
                start = i + 1;
            }
            entry.append(part);
            if (!goesOn) {
                found.put(keyOf(entry), start);
                entry = null;
            }
        }
        if (entry != null) {
            found.put(keyOf(entry), start);
        }
        return found;
    }

    // The parser skips only these before a key or a continued line, not every whitespace.
    private static String withoutLeadingBlanks(String line) {
        int i = 0;
        while (i < line.length() && " \t\f".indexOf(line.charAt(i)) >= 0) {
            i++;
        }
        return line.substring(i);
    }

    // A line goes on when it ends in an odd number of backslashes.
    private static boolean endsContinued(String line) {
        int count = 0;
        for (int i = line.length() - 1; i >= 0 && line.charAt(i) == '\\'; i--) {
            count++;
        }
        return count % 2 == 1;
    }

    // The joined entry is read by the same parser, so an escaped key names what it names.
    private static String keyOf(CharSequence entry) {
        Properties one = new Properties();
        try {
            one.load(new StringReader(entry.toString()));
        } catch (IOException | IllegalArgumentException e) {
            return "";
        }
        return one.stringPropertyNames().stream().findFirst().orElse("");
    }
}
