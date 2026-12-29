package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.junit.jupiter.api.Test;

/** Harm prevented: the hosts of settings other than those the build reads are answered. */
class SettingsNamedInMavenConfigTest extends UnusualCheckoutCase {
    private static final String MIRROR =
            """
            <settings><mirrors><mirror>
              <id>m</id><mirrorOf>*</mirrorOf><url>https://named.example.org/</url>
            </mirror></mirrors></settings>
            """;

    @Test
    void inTheCheckoutAreTheCheckouts() throws IOException {
        f.pom("ci/settings.xml", MIRROR)
                .pom(".mvn/maven.config", "-s\nci/settings.xml\n")
                .pom("pom.xml", project("child", ""));

        RepositoryHost host = host(f.answer(), "named.example.org");

        assertThat(host.origin()).as("it lies in the checkout").isEqualTo(Origin.CHECKOUT);
        assertThat(host.place().file()).as("with its file").isEqualTo("ci/settings.xml");
    }

    @Test
    void underTheHomeAreYours() throws IOException {
        Files.writeString(f.home.resolve("named.xml"), MIRROR);
        f.pom(".mvn/maven.config", "--settings\n" + f.home.resolve("named.xml") + "\n")
                .pom("pom.xml", project("child", ""));

        RepositoryHost host = host(f.answer(), "named.example.org");

        assertThat(host.origin()).as("it lies under the home").isEqualTo(Origin.YOURS);
        assertThat(host.place().file()).as("relative to the home").isEqualTo("named.xml");
    }

    @Test
    void elsewhereAreTheMachinesWithAnAbsolutePath() throws IOException {
        Path elsewhere = Files.writeString(root.resolve("elsewhere.xml"), MIRROR);
        f.pom(".mvn/maven.config", "-s\n" + elsewhere + "\n").pom("pom.xml", project("child", ""));

        RepositoryHost host = host(f.answer(), "named.example.org");

        assertThat(host.origin()).as("neither home nor checkout").isEqualTo(Origin.MACHINE);
        assertThat(host.place().file())
                .as("only there a path may be absolute")
                .isEqualTo(elsewhere.toRealPath().toString());
    }

    @Test
    void onOneLineWithTheOptionAreAPathWithASpace() throws IOException {
        f.pom("ci/settings.xml", MIRROR)
                .pom(".mvn/maven.config", "-s ci/settings.xml\n")
                .pom("pom.xml", project("child", ""));

        assertThat(f.answer().unplaced())
                .as("each line is one argument, and Maven stops on that path")
                .anyMatch(u -> u.failure() && u.note().contains("ci/settings.xml"));
    }

    @Test
    void thatAreMissingAreNamed() throws IOException {
        f.pom(".mvn/maven.config", "-smissing.xml\n").pom("pom.xml", project("child", ""));

        assertThat(f.answer().unplaced())
                .as("Maven stops on them, and the answer does not pretend they are empty")
                .anyMatch(u -> u.failure() && u.note().contains("missing.xml"));
    }
}
