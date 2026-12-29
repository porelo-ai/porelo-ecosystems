package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.properties;
import static org.fuin.porelo.ecosystem.maven.Fixture.repository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Harm prevented: one broken pom takes the whole answer down. */
class APomThatBreaksTheBuilderTest extends UnusualCheckoutCase {
    @Test
    void anInvalidTimestampFormatIsNamedAndTheRestAnswers() throws IOException {
        f.pom(
                        "pom.xml",
                        project(
                                "root",
                                repository("r", "https://r.example.org/m")
                                        + "  <modules><module>bad</module></modules>\n"))
                .pom(
                        "bad/pom.xml",
                        project("bad", properties("maven.build.timestamp.format", "invalid")));

        RepositoryHostsAnswer answer = f.answer();

        assertThat(hosts(answer)).as("the rest answers").contains("r.example.org");
        assertThat(answer.unplaced())
                .as("the pom named")
                .anyMatch(u -> u.failure() && u.place().file().equals("bad/pom.xml"));
    }

    private static String doubling(String reference) {
        StringBuilder levels = new StringBuilder("<p0>xxxxxxxxxxxxxxxx</p0>");
        for (int i = 1; i <= 40; i++) {
            levels.append(
                    "<p%d>%s%s</p%d>"
                            .formatted(
                                    i, reference.formatted(i - 1), reference.formatted(i - 1), i));
        }
        return levels.toString();
    }

    @Timeout(120)
    @Test
    void manyReferencesToALargeValueAreNamed() throws IOException {
        String large = "x".repeat(1024 * 1024);
        String references = "${large}".repeat(100_000);
        f.pom(
                "pom.xml",
                project(
                        "bomb",
                        "  <properties><large>"
                                + large
                                + "</large><many>"
                                + references
                                + "</many></properties>\n"
                                + repository("r", "https://${many}.example.org/")));

        assertThat(f.answer().unplaced())
                .as("an answer, not a crash")
                .anyMatch(u -> u.failure() && u.note().startsWith("refused"));
    }

    @Test
    void aSiblingOfARefusedModuleStillAnswers() throws IOException {
        f.pom(
                        "pom.xml",
                        project(
                                "root",
                                "  <modules><module>bomb</module><module>clean</module></modules>\n"))
                .pom(
                        "bomb/pom.xml",
                        project(
                                "bomb",
                                "  <properties>"
                                        + doubling("${p%d}")
                                        + "</properties>\n"
                                        + repository("b", "https://${p40}.example.org/")))
                .pom(
                        "clean/pom.xml",
                        project("clean", repository("c", "https://clean.example.org/m")));

        assertThat(hosts(f.answer()))
                .as("what one module asked for does not count against the next")
                .contains("clean.example.org");
    }

    @Test
    void aCycleOfPropertiesInAnIdIsNamedAndNoMirrorIsBypassed() throws IOException {
        f.settings(
                        """
                        <settings><mirrors><mirror>
                          <id>m</id><mirrorOf>*,!default</mirrorOf>
                          <url>https://mirror.example.org/</url>
                        </mirror></mirrors></settings>
                        """)
                .pom(
                        "pom.xml",
                        project(
                                "child",
                                "  <properties><a>${b}</a><b>${a}</b></properties>\n"
                                        + repository("${a}", "https://other.example.org/m")));

        RepositoryHostsAnswer answer = f.answer();

        assertThat(hosts(answer))
                .as("an id Maven could not fill in is not the id default")
                .doesNotContain("other.example.org");
        assertThat(answer.unknowns())
                .as("the builder's problem is named")
                .anyMatch(u -> u.why().contains("cycle") || u.why().contains("recursive"));
    }

    @Test
    void aPomReachingItselfThroughLinksIsReadOnce() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "root",
                        repository("r", "https://r.example.org/m")
                                + "  <modules><module>a</module><module>b</module></modules>\n"));
        Files.createSymbolicLink(f.checkout.resolve("a"), Path.of("."));
        Files.createSymbolicLink(f.checkout.resolve("b"), Path.of("."));

        RepositoryHostsAnswer answer = f.answer();

        assertThat(answer.unknowns())
                .as("no pom refused for the loop")
                .noneMatch(u -> u.why().startsWith("refused"));
        assertThat(hosts(answer)).as("and it answers").contains("r.example.org");
    }
}
