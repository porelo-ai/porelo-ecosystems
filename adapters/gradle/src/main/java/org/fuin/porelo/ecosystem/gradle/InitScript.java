package org.fuin.porelo.ecosystem.gradle;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.fuin.porelo.ecosystem.api.File;
import org.fuin.porelo.ecosystem.api.Repository;

/**
 * The script a task's Gradle runs before every build, which points each declared repository at the
 * address Porelo gives for it, the broker's where a credential reads it.
 */
final class InitScript {
    private static final String PATH = ".gradle/init.d/porelo-repositories.gradle";
    private static final String ENTRIES = "/* repositories */";
    private static final String TEMPLATE = "init.gradle";

    // As RepositoryName makes them; another adapter's are other repositories.
    private static final Pattern OURS = Pattern.compile("gradle-[a-z0-9-]+-[0-9a-f]{8}");

    private InitScript() {}

    /** No credential stands in it: the broker adds that, so the file needs no guarding. */
    static List<File> of(List<Repository> repositories) {
        String entries =
                repositories.stream()
                        .filter(r -> OURS.matcher(r.name()).matches() && !keepsItsAddress(r))
                        .map(r -> "    " + quoted(r.name()) + ": " + quoted(r.url()) + ",\n")
                        .collect(Collectors.joining());
        return entries.isEmpty()
                ? List.of()
                : List.of(new File(PATH, template().replace(ENTRIES + "\n", entries), false));
    }

    // Declared under the name of the very address given: the build's own scripts say the same.
    private static boolean keepsItsAddress(Repository repository) {
        try {
            return RepositoryName.of(repository.url()).equals(repository.name());
        } catch (IllegalArgumentException | NullPointerException e) {
            return false;
        }
    }

    private static String quoted(String text) {
        return "'"
                + text.replace("\\", "\\\\")
                        .replace("'", "\\'")
                        .replace("\n", "\\n")
                        .replace("\r", "\\r")
                + "'";
    }

    private static String template() {
        try (InputStream in = InitScript.class.getResourceAsStream(TEMPLATE)) {
            if (in == null) {
                throw new IllegalStateException("the adapter is built without its init script");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
