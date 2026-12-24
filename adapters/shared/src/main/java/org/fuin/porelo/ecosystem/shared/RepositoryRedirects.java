package org.fuin.porelo.ecosystem.shared;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The package repositories several adapters use that answer a file by a redirect to another host,
 * which a build must reach too. No request is made to find out.
 */
public final class RepositoryRedirects {
    // As each host answered when asked for a file and for metadata.
    private static final Map<String, List<String>> TARGETS =
            Map.of(
                    "maven.google.com",
                    List.of("dl.google.com"),
                    "plugins.gradle.org",
                    List.of("plugins-artifacts.gradle.org", "repo.maven.apache.org"));

    private RepositoryRedirects() {}

    /**
     * The hosts a repository's host redirects to.
     *
     * @param host the host of the repository's address
     * @return the hosts, none when it is not known to redirect
     */
    public static List<String> of(String host) {
        return TARGETS.getOrDefault(host.toLowerCase(Locale.ROOT), List.of());
    }
}
