package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.properties;
import static org.fuin.porelo.ecosystem.maven.Fixture.repository;

import java.io.IOException;
import org.junit.jupiter.api.Test;

/** Harm prevented: the person's own settings are misread, and their override is lost. */
class SettingsElementsNamedLikeOthersTest extends UnusualCheckoutCase {
    @Test
    void aPropertyNamedProfileDoesNotEndTheProfile() throws IOException {
        settingsProfile(
                        """
                        <properties>
                          <profile>dev</profile>
                          <repo.host>settings.example.org</repo.host>
                        </properties>
                        """)
                .pom(
                        "pom.xml",
                        project(
                                "child",
                                properties("repo.host", "other.example.org")
                                        + repository("r", "https://${repo.host}/m")));

        assertThat(hosts(f.answer()))
                .as("the person's value still wins")
                .contains("settings.example.org")
                .doesNotContain("other.example.org");
    }

    @Test
    void aPropertyNamedMirrorOrRepositoryIsAProperty() throws IOException {
        settingsProfile(
                        """
                        <properties>
                          <mirror>m</mirror>
                          <repository>r</repository>
                          <repo.host>settings.example.org</repo.host>
                        </properties>
                        """
                                + repository("corp", "https://${repo.host}/m"))
                .pom("pom.xml", project("child", ""));

        assertThat(hosts(f.answer()))
                .as("the profile's repository stays, filled in by the person's value")
                .contains("settings.example.org");
    }

    @Test
    void aServerInAServersConfigurationIsNoServer() throws IOException {
        f.settings(
                        """
                        <settings><servers><server>
                          <id>real</id>
                          <configuration><server><id>inner</id></server></configuration>
                        </server></servers></settings>
                        """)
                .pom("pom.xml", project("child", repository("inner", "https://r.example.org/")));

        assertThat(host(f.answer(), "r.example.org").server().known())
                .as("no credential is claimed for an id no server has")
                .isFalse();
    }

    @Test
    void aMirrorForOtherLayoutsLeavesARepositoryAlone() throws IOException {
        f.settings(
                        """
                        <settings><mirrors><mirror>
                          <id>m</id><mirrorOf>*</mirrorOf><mirrorOfLayouts>p2</mirrorOfLayouts>
                          <url>https://mirror.example.org/</url>
                        </mirror></mirrors></settings>
                        """)
                .pom("pom.xml", project("child", repository("r", "https://r.example.org/m")));

        assertThat(hosts(f.answer()))
                .as("the repository's default layout is not among them")
                .contains("r.example.org")
                .doesNotContain("mirror.example.org");
    }
}
