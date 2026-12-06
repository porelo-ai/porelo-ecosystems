package org.fuin.porelo.ecosystem.maven;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

/**
 * The checkout and person's home every test of unusual poms and settings starts from, and the
 * helpers that read its answer.
 */
abstract class UnusualCheckoutCase {
    @TempDir Path root;
    Fixture f;

    @BeforeEach
    void fixture() throws IOException {
        f = new Fixture(root);
    }

    static List<String> hosts(RepositoryHostsAnswer answer) {
        return answer.hosts().stream().map(RepositoryHost::host).distinct().toList();
    }

    static RepositoryHost host(RepositoryHostsAnswer answer, String name) {
        return answer.hosts().stream()
                .filter(h -> h.host().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError(name + " not in " + answer));
    }

    /** Settings with one active profile holding what is given. */
    Fixture settingsProfile(String body) throws IOException {
        return f.settings(
                """
                <settings>
                  <profiles>
                    <profile>
                      <id>corp</id>
                %s
                    </profile>
                  </profiles>
                  <activeProfiles><activeProfile>corp</activeProfile></activeProfiles>
                </settings>
                """
                        .formatted(body));
    }
}
