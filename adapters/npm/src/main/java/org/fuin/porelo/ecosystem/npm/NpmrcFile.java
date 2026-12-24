package org.fuin.porelo.ecosystem.npm;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.api.File;
import org.fuin.porelo.ecosystem.api.Repository;

/** The {@code .npmrc} by which a task's npm, pnpm and Yarn 1 reach the project's registries. */
final class NpmrcFile {
    private static final String PATH = ".npmrc";

    // What the file's own reader takes as it stands: no comment, quote, variable or line's end.
    private static final Pattern PLAIN = Pattern.compile("https?://[A-Za-z0-9.:/_~%+@\\[\\]-]+");

    private NpmrcFile() {}

    /**
     * Writes the file. No credential stands in it: the broker adds that.
     *
     * @param repositories the registries, each at the address the task reaches it by
     * @param scopes the scopes a registry serves, by its name; one not named is the default
     */
    static List<File> of(List<Repository> repositories, Map<String, List<String>> scopes) {
        if (repositories.isEmpty()) {
            return List.of();
        }
        StringBuilder text = new StringBuilder();
        String byDefault = "";
        for (Repository one : repositories) {
            if (!PLAIN.matcher(one.url()).matches()) {
                throw NpmExtension.refused(
                        "tool_repositories." + one.name(), "has an address no .npmrc can hold");
            }
            if (scopes.containsKey(one.name())) {
                scopes.getOrDefault(one.name(), List.of())
                        .forEach(s -> line(text, s + ":registry", one.url()));
            } else if (byDefault.isEmpty()) {
                byDefault = one.name();
                line(text, "registry", one.url());
            } else {
                throw NpmExtension.refused(
                        "tool_repositories." + one.name(),
                        "is a second default registry beside "
                                + byDefault
                                + "; name its scopes under extensions.npm.scopes");
            }
        }
        return List.of(new File(PATH, text.toString(), false));
    }

    private static void line(StringBuilder text, String key, String url) {
        text.append(key).append('=').append(url).append('\n');
    }
}
