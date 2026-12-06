package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.repository;

import java.io.IOException;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: the host's machine decides what the build in its box will reach. */
class AProfileOnTheMachineTest extends UnusualCheckoutCase {
    @ParameterizedTest
    @ValueSource(
            strings = {
                "<property><name>env.CI</name></property>",
                "<property><name>!env.CI</name></property>",
                "<property><name>java.version</name></property>",
                "<jdk>[1,)</jdk>",
                "<os><family>unix</family></os>",
                "<file><exists>${user.home}/marker</exists></file>",
                "<file><exists>../marker</exists></file>",
                "<property><name>!turn.on</name></property><jdk>[1,)</jdk>",
            })
    void isNamedAndItsRepositoryIsNotAnswered(String condition) throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                          <profiles><profile>
                            <id>p</id>
                            <activation>%s</activation>
                            <repositories>
                              <repository><id>r</id><url>https://p.example.org/m</url></repository>
                            </repositories>
                          </profile></profiles>
                        """
                                .formatted(condition)));

        RepositoryHostsAnswer answer = f.answer();

        assertThat(hosts(answer)).as("it stays off").doesNotContain("p.example.org");
        assertThat(answer.unknowns())
                .as("and is named")
                .anyMatch(u -> u.what().equals("profile p"));
    }

    @Test
    void aModuleBesideTheCheckoutIsRead() throws IOException {
        Files.createDirectories(root.resolve("beside"));
        Files.writeString(
                root.resolve("beside/pom.xml"),
                project("b", repository("b", "https://beside.example.org/m")));
        f.pom("pom.xml", project("root", "  <modules><module>../beside</module></modules>\n"));

        assertThat(hosts(f.answer())).as("as the build reads it").contains("beside.example.org");
    }
}
