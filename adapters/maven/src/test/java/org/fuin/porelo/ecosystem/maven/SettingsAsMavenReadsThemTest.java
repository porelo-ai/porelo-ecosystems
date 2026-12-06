package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.parent;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.repository;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: the person's own settings are read differently from how Maven reads them. */
class SettingsAsMavenReadsThemTest extends UnusualCheckoutCase {
    @ParameterizedTest
    @ValueSource(strings = {"<localRepository/>", "<localRepository>  </localRepository>"})
    void anEmptyLocalRepositoryIsTheDefault(String element) throws IOException {
        f.settings("<settings>" + element + "</settings>")
                .localPom(
                        "org.example",
                        "grand",
                        "1",
                        project("grand", repository("r", "https://local.example.org/m")))
                .pom("pom.xml", project("child", parent("grand", "")));

        assertThat(hosts(f.answer()))
                .as("the parent is found where Maven looks, not where the process runs")
                .contains("local.example.org");
    }

    @Test
    void aRepositoryCoveredByAMirrorIsReplacedThoughItsUrlCannotBeRead() throws IOException {
        f.settings(
                        """
                        <settings><mirrors><mirror>
                          <id>corp</id><mirrorOf>snapshots</mirrorOf>
                          <url>https://mirror.example.org/s</url>
                        </mirror></mirrors></settings>
                        """)
                .pom("pom.xml", project("child", repository("snapshots", "${env.SNAPSHOT_URL}")));

        RepositoryHostsAnswer answer = f.answer();

        assertThat(hosts(answer))
                .as("a mirror is selected by the id alone")
                .contains("mirror.example.org");
        assertThat(answer.unknowns())
                .as("so nothing is missing for the URL it replaces")
                .noneMatch(u -> u.what().contains("SNAPSHOT_URL"));
    }

    @Test
    void aSettingsRepositorysLayoutDecidesItsMirror() throws IOException {
        f.settings(
                        """
                        <settings>
                          <mirrors><mirror>
                            <id>m</id><mirrorOf>*</mirrorOf>
                            <mirrorOfLayouts>default</mirrorOfLayouts>
                            <url>https://mirror.example.org/</url>
                          </mirror></mirrors>
                          <profiles><profile>
                            <id>corp</id>
                            <repositories><repository>
                              <id>p2-repo</id><layout>p2</layout>
                              <url>https://p2.example.org/repo</url>
                            </repository></repositories>
                          </profile></profiles>
                          <activeProfiles><activeProfile>corp</activeProfile></activeProfiles>
                        </settings>
                        """)
                .pom("pom.xml", project("child", ""));

        assertThat(hosts(f.answer()))
                .as("another layout goes straight to its host")
                .contains("p2.example.org");
    }
}
