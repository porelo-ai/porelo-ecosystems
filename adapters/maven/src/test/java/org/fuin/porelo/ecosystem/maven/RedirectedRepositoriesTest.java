package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.repository;

import java.io.IOException;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;

/** Harm prevented: a build stops at a host its repository redirects to, which nothing named. */
class RedirectedRepositoriesTest extends DetectionCase {
    @Test
    void theHostARepositoryRedirectsToIsNamedAtTheRepositorysPlace() throws IOException {
        f.pom("pom.xml", project("child", repository("google", "https://maven.google.com")));

        Finding target = only("host.dl.google.com");

        assertThat(target.value()).as("the host the files come from").isEqualTo("dl.google.com");
        assertThat(target.line())
                .as("the repository's own line")
                .isEqualTo(only("host.maven.google.com").line())
                .isPositive();
        assertThat(target.file()).as("the repository's own file").isEqualTo("pom.xml");
        assertThat(target.note()).as("which host redirects").contains("maven.google.com redirects");
    }

    @Test
    void aRepositoryNotKnownToRedirectAnswersItsOwnHostAlone() throws IOException {
        f.pom("pom.xml", project("child", repository("own", "https://repo.example.org/maven")));

        assertThat(detect().findings())
                .as("the repository's host and Maven's built-in ones")
                .filteredOn(x -> x.key().startsWith("host."))
                .extracting(Finding::value)
                .containsOnly("repo.example.org", "repo.maven.apache.org");
    }
}
