package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.repository;

import java.io.IOException;
import org.junit.jupiter.api.Test;

/** Harm prevented: a mirror is answered as certain while the build may go around it. */
class AMirrorThatDependsOnWhatIsNotReadTest extends UnusualCheckoutCase {
    private void mirrorOf(String pattern) throws IOException {
        f.settings(
                """
                <settings><mirrors><mirror>
                  <id>m</id><mirrorOf>%s</mirrorOf><url>https://mirror.example.org/</url>
                </mirror></mirrors></settings>
                """
                        .formatted(pattern));
    }

    @Test
    void isAnsweredWithAnUnknownWhenItsPatternAsksTheUrl() throws IOException {
        mirrorOf("external:*");
        f.pom("pom.xml", project("child", repository("r", "${env.LOCAL}")));

        RepositoryHostsAnswer answer = f.answer();

        assertThat(hosts(answer)).as("the mirror").contains("mirror.example.org");
        assertThat(answer.unknowns())
                .as("and what could send the build elsewhere")
                .anyMatch(u -> u.what().equals("${env.LOCAL}"));
    }

    @Test
    void isAnsweredWithAnUnknownWhenItsPatternAsksAnIdNotRead() throws IOException {
        mirrorOf("*,!internal");
        f.pom("pom.xml", project("child", repository("${env.REPO}", "https://r.example.org/")));

        RepositoryHostsAnswer answer = f.answer();

        assertThat(hosts(answer)).as("the mirror").contains("mirror.example.org");
        assertThat(answer.unknowns())
                .as("and what could send the build elsewhere")
                .anyMatch(u -> u.what().equals("${env.REPO}"));
    }

    @Test
    void isCertainWhenItsPatternAsksNothing() throws IOException {
        mirrorOf("*");
        f.pom("pom.xml", project("child", repository("${env.REPO}", "${env.LOCAL}")));

        assertThat(f.answer().unknowns())
                .as("every repository goes to the mirror, whatever these hold")
                .noneMatch(u -> u.what().contains("env."));
    }
}
