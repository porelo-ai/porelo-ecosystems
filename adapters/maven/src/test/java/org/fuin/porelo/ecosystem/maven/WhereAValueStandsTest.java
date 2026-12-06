package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.repository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.junit.jupiter.api.Test;

/** Harm prevented: a value is placed in the wrong file, through a name, a link or a file. */
class WhereAValueStandsTest extends UnusualCheckoutCase {
    @Test
    void aDirectoryWithAColonInItsNameIsStillTheCheckouts() throws IOException {
        f.pom("pom.xml", project("root", "  <modules><module>x:</module></modules>\n"))
                .pom("x:/pom.xml", project("m", repository("r", "https://other.example.org/m")));

        RepositoryHost host = host(f.answer(), "other.example.org");

        assertThat(host.origin())
                .as("a path holding a colon and a slash is no built-in source")
                .isEqualTo(Origin.CHECKOUT);
        assertThat(host.place().file()).as("with its file").isEqualTo("x:/pom.xml");
    }

    @Test
    void settingsLinkedIntoTheCheckoutAreTheCheckouts() throws IOException {
        f.pom("pom.xml", project("child", ""));
        Path written =
                Files.writeString(
                        f.checkout.resolve("other-settings.xml"),
                        """
                        <settings><mirrors><mirror>
                          <id>m</id><mirrorOf>*</mirrorOf>
                          <url>https://other.example.org/</url>
                        </mirror></mirrors></settings>
                        """);
        Files.createDirectories(f.home.resolve(".m2"));
        Files.createSymbolicLink(f.home.resolve(".m2/settings.xml"), written);

        assertThat(host(f.answer(), "other.example.org").origin())
                .as("it stands in the checkout")
                .isEqualTo(Origin.CHECKOUT);
    }
}
