package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: the image holds a Maven too old for the build, or fetches one unasked. */
class MavenTest extends DetectionCase {
    private static final String WRAPPER = ".mvn/wrapper/maven-wrapper.properties";

    @Test
    void theWrappersVersionIsAnsweredAndItsHostIsAHost() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(
                        WRAPPER,
                        "# pinned\ndistributionUrl=https\\://dl.example.org/apache-maven-3.9.15-bin.zip\n");

        Finding maven = only("maven.version");
        Finding host = only("host.dl.example.org");

        assertThat(maven.value()).isEqualTo("3.9.15");
        assertThat(maven.file()).isEqualTo(WRAPPER);
        assertThat(maven.line()).as("the line, past the comment").isEqualTo(2);
        assertThat(host.part()).as("the build goes there first").isEqualTo(Finding.Part.RULES);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "distributionUrl = https\\://dl.example.org/apache-maven-3.9.15-bin.zip\n",
                "  distributionUrl: https\\://dl.example.org/apache-maven-3.9.15-bin.zip\n",
                "distributionUrl=https\\://dl.example.org/\\\n    apache-maven-3.9.15-bin.zip\n"
            })
    void theWrapperIsReadInEveryFormItsPropertiesAllow(String written) throws IOException {
        f.pom("pom.xml", project("child", "")).pom(WRAPPER, "# pinned\n! too\n" + written);

        assertThat(only("maven.version").value())
                .as("the wrapper reads this file as properties")
                .isEqualTo("3.9.15");
        assertThat(only("maven.version").line()).as("where the URL starts").isEqualTo(3);
        assertThat(only("host.dl.example.org").line()).isEqualTo(3);
    }

    @Test
    void anEnforcerRangeIsAnsweredAsWritten() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.apache.maven.plugins",
                                "maven-enforcer-plugin",
                                """
                                <executions><execution><configuration><rules><requireMavenVersion>
                                  <version>[3.9,)</version>
                                </requireMavenVersion></rules></configuration></execution></executions>
                                """)));

        assertThat(only("maven.version").value()).isEqualTo("[3.9,)");
    }

    @Test
    void aPomAskingNothingStillNeedsAMaven() throws IOException {
        f.pom("pom.xml", project("child", ""));

        Finding maven = only("maven.version");

        assertThat(maven.value()).as("any").isEmpty();
        assertThat(maven.unknown()).as("nothing hides it: nothing asks").isFalse();
        assertThat(maven.note()).contains("any Maven");
    }
}
