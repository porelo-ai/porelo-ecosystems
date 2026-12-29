package org.fuin.porelo.ecosystem.npm;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.Place;

/** The settings of one {@code .npmrc}, as npm's own reader of such files takes them. */
final class Npmrc {
    /**
     * A setting as written. Its value may be a secret: only what is known to be an address is
     * answered from it.
     */
    record Setting(String value, Place at) {
        @Override
        public String toString() {
            return "a setting at " + at;
        }
    }

    private static final String UNREAD =
            "is too large or cannot be read, so the registries it names are not known";
    private static final Pattern YARN_PAIR =
            Pattern.compile("\"?([^\"\\s#]+)\"?\\s+\"?([^\"\\s]+)\"?\\s*");

    private Npmrc() {}

    /**
     * Reads a file.
     *
     * @return its settings by key, the last of each; none when there is no such file
     */
    static Map<String, Setting> read(Checkout checkout, Path file, Reached reached) {
        if (BoundedFile.unreadable(file, BoundedFile.BY_HAND)) {
            reached.failure(checkout.at(file, 0), UNREAD);
        }
        Map<String, Setting> settings = new LinkedHashMap<>();
        List<String> lines =
                BoundedFile.text(file, BoundedFile.BY_HAND)
                        .map(text -> text.lines().toList())
                        .orElse(List.of());
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).strip();
            int equals = line.indexOf('=');
            if (equals > 0 && !line.startsWith(";") && !line.startsWith("#")) {
                settings.put(
                        line.substring(0, equals).strip(),
                        new Setting(
                                value(line.substring(equals + 1).strip()),
                                checkout.at(file, i + 1)));
            }
        }
        return settings;
    }

    /** Reads the {@code .yarnrc} of Yarn 1, which parts a key from its value by a blank. */
    static Map<String, Setting> readYarn(Checkout checkout, Path file, Reached reached) {
        if (BoundedFile.unreadable(file, BoundedFile.BY_HAND)) {
            reached.failure(checkout.at(file, 0), UNREAD);
        }
        Map<String, Setting> settings = new LinkedHashMap<>();
        List<String> lines =
                BoundedFile.text(file, BoundedFile.BY_HAND)
                        .map(text -> text.lines().toList())
                        .orElse(List.of());
        for (int i = 0; i < lines.size(); i++) {
            Matcher pair = YARN_PAIR.matcher(lines.get(i));
            if (pair.matches()) {
                settings.put(pair.group(1), new Setting(pair.group(2), checkout.at(file, i + 1)));
            }
        }
        return settings;
    }

    // In quotes as it stands, otherwise up to a comment.
    private static String value(String written) {
        if (written.length() > 1
                && (written.startsWith("\"") || written.startsWith("'"))
                && written.endsWith(written.substring(0, 1))) {
            return written.substring(1, written.length() - 1);
        }
        return written.replaceFirst("\\s*[;#].*", "");
    }
}
