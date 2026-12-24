package org.fuin.porelo.ecosystem.gradle;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.RepositoryRedirects;

/** The hosts a build downloads from, each once, with those it redirects to. */
final class Hosts {
    /** Where Gradle and foojay keep what they name: a release on GitHub, and its files. */
    private static final List<String> GITHUB_RELEASES =
            List.of("github.com", "release-assets.githubusercontent.com");

    // Gradle's own services, as each answered when asked for a file.
    private static final Map<String, List<String>> SERVICES =
            Map.of(
                    "services.gradle.org", GITHUB_RELEASES,
                    "api.foojay.io", GITHUB_RELEASES,
                    "github.com", List.of("release-assets.githubusercontent.com"));

    private final Set<String> seen = new LinkedHashSet<>();
    private final List<Finding> findings = new ArrayList<>();

    /** Every host added, the first place each is needed at. */
    List<Finding> findings() {
        return List.copyOf(findings);
    }

    /**
     * Adds a host and those behind it.
     *
     * @param host the host
     * @param place where it is asked for
     * @param why what is fetched from it
     */
    void add(String host, Place place, String why) {
        for (Finding each : reached(host, place, why)) {
            if (seen.add(each.value())) {
                findings.add(each);
            }
        }
    }

    /** A host and those behind it, for one need alone. */
    static List<Finding> reached(String host, Place place, String why) {
        List<Finding> all = new ArrayList<>(List.of(finding(host, place, why)));
        List<String> behind = SERVICES.getOrDefault(host, RepositoryRedirects.of(host));
        behind.forEach(each -> all.add(finding(each, place, host + " redirects there")));
        return all;
    }

    private static Finding finding(String host, Place place, String why) {
        return Answers.rule("host." + host, host, place, why);
    }
}
