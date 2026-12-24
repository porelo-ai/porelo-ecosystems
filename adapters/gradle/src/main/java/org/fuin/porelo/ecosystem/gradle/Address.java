package org.fuin.porelo.ecosystem.gradle;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.shared.HostUrl;
import org.jspecify.annotations.Nullable;

/**
 * What a script says of a repository's address, as far as it can be read without running it.
 *
 * @param host its host
 * @param url the whole address, or null where the build makes a part of it
 * @param property the property it is read from, or null
 */
record Address(String host, @Nullable String url, GradleProperties.@Nullable Property property) {
    private static final String NAME = "([A-Za-z_][\\w.-]*)";
    private static final String PROPERTY =
            "(?:(?:project|rootProject|settings|providers|extra)\\s*\\.\\s*)?"
                    + "(?:(?:findProperty|property|gradleProperty|get)\\s*\\(\\s*[\"']"
                    + NAME
                    + "[\"']\\s*\\)(?:\\s*\\.\\s*(?:get|toString)\\(\\))?|([A-Za-z_]\\w*))";
    private static final Pattern EXPRESSION = Pattern.compile(PROPERTY);
    private static final Pattern LEADING =
            Pattern.compile("^(?:\\$\\{\\s*" + PROPERTY + "\\s*}|\\$([A-Za-z_]\\w*))");
    private static final Pattern FOLDER =
            Pattern.compile(
                    "^(?:[\"']\\$\\{?)?(?:project\\.|rootProject\\.)?(?:rootDir|projectDir|buildDir|layout|file)\\b");
    // The host is literal though the path is made by the build, such as from a version.
    private static final Pattern LITERAL_HOST =
            Pattern.compile(
                    "^[a-z][a-z0-9+.-]*://(?:[^/@]*@)?([A-Za-z0-9.-]+)(?::\\d+)?(?:[/?#].*)?$");

    /** What an expression of a script comes to. */
    sealed interface Read {
        /** An address with a host. */
        record Known(Address address) implements Read {}

        /** A folder, or a file of the machine. */
        record NoHost() implements Read {}

        /** The build's code makes it. */
        record Unknown() implements Read {}
    }

    /**
     * Reads an expression.
     *
     * @param script the script
     * @param offset where the expression begins
     * @param properties what a name in it stands for
     */
    static Read read(Script script, int offset, GradleProperties properties) {
        String written = script.value(offset);
        // What the code adds is as unknown as a name in the string.
        String more = script.goesOn(offset) ? "$" : "";
        if (written.isEmpty()) {
            return new Read.Unknown();
        }
        if (FOLDER.matcher(written).find()) {
            return new Read.NoHost();
        }
        char quote = written.charAt(0);
        if (quote != '"' && quote != '\'') {
            Matcher expression = EXPRESSION.matcher(written);
            return expression.matches()
                    ? named(first(expression, 1, 2), more, properties)
                    : new Read.Unknown();
        }
        String text = unquoted(written) + more;
        if (more.isEmpty() && (quote == '\'' || !text.contains("$"))) {
            return literal(text);
        }
        Matcher leading = LEADING.matcher(text);
        if (quote == '"' && leading.find()) {
            return named(first(leading, 1, 2, 3), text.substring(leading.end()), properties);
        }
        return host(text)
                .<Read>map(host -> new Read.Known(new Address(host, null, null)))
                .orElseGet(Read.Unknown::new);
    }

    private static String unquoted(String written) {
        int from = 0;
        int to = written.length();
        while (from < to && "\"'".indexOf(written.charAt(from)) >= 0) {
            from++;
        }
        while (to > from && "\"'".indexOf(written.charAt(to - 1)) >= 0) {
            to--;
        }
        return written.substring(from, to);
    }

    private static Read literal(String text) {
        Optional<HostUrl> url = HostUrl.parse(text);
        if (url.isPresent()) {
            return new Read.Known(new Address(url.get().host(), url.get().url(), null));
        }
        return text.strip().toLowerCase(Locale.ROOT).startsWith("http")
                ? new Read.Unknown()
                : new Read.NoHost();
    }

    // A property's value is shown only as the address it is, never as a part of another.
    private static Read named(String name, String rest, GradleProperties properties) {
        Optional<GradleProperties.Property> property = properties.forAddress(name);
        return property.flatMap(
                        p ->
                                HostUrl.parse(p.value())
                                        .<Read>map(
                                                url ->
                                                        new Read.Known(
                                                                new Address(
                                                                        url.host(),
                                                                        whole(url, rest),
                                                                        p))))
                .orElseGet(Read.Unknown::new);
    }

    private static @Nullable String whole(HostUrl base, String rest) {
        return rest.contains("$")
                ? null
                : HostUrl.parse(base.url() + rest).map(HostUrl::url).orElse(null);
    }

    private static Optional<String> host(String text) {
        Matcher host = LITERAL_HOST.matcher(text.strip());
        return host.matches()
                ? Optional.of(host.group(1).toLowerCase(Locale.ROOT))
                : Optional.empty();
    }

    private static String first(Matcher matcher, int... groups) {
        for (int group : groups) {
            if (matcher.group(group) != null) {
                return matcher.group(group);
            }
        }
        return "";
    }
}
