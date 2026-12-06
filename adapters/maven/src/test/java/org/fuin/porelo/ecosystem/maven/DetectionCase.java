package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

/**
 * The checkout and person's home every detection test starts from, and the helpers that call the
 * adapter.
 */
abstract class DetectionCase {
    @TempDir Path root;
    Fixture f;

    @BeforeEach
    void fixture() throws IOException {
        f = new Fixture(root);
    }

    Detection detect() {
        return new MavenEcosystem().detect(f.checkout, f.home);
    }

    Finding only(String key) {
        List<Finding> found =
                detect().findings().stream().filter(x -> x.key().equals(key)).toList();
        assertThat(found).as("one finding under %s in %s", key, found).hasSize(1);
        return found.get(0);
    }

    static String plugin(String group, String artifact, String body) {
        return """
                  <build><plugins><plugin>
                    <groupId>%s</groupId><artifactId>%s</artifactId>
                    %s
                  </plugin></plugins></build>
                """
                .formatted(group, artifact, body);
    }
}
