package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;

/** Harm prevented: Spotless fails every shell script on an shfmt the image lacks or differs. */
class TheShellFormatterTest extends DetectionCase {
    private static final String MANAGED =
            """
              <properties><shfmt.version>3.12.0</shfmt.version></properties>
              <build><pluginManagement><plugins><plugin>
                <groupId>com.diffplug.spotless</groupId>
                <artifactId>spotless-maven-plugin</artifactId>
                <configuration>
                  <java><googleJavaFormat/></java>
                  <shell>
                    <shfmt>
                      %s
                    </shfmt>
                  </shell>
                </configuration>
              </plugin></plugins></pluginManagement></build>
            """;
    private static final String USED =
            """
              <build><plugins><plugin>
                <groupId>com.diffplug.spotless</groupId>
                <artifactId>spotless-maven-plugin</artifactId>
              </plugin></plugins></build>
            """;

    private void parentManaging(String shfmt) throws IOException {
        f.pom("parent/pom.xml", project("parent", MANAGED.formatted(shfmt)))
                .pom(
                        "pom.xml",
                        project("child", Fixture.parent("parent", "parent/pom.xml") + USED));
    }

    private static int lineOf(String xml, String text) {
        List<String> lines = xml.lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(text)) {
                return i + 1;
            }
        }
        throw new AssertionError("no line holds " + text);
    }

    @Test
    void aPinnedShfmtManagedThroughAPropertyIsAnsweredAtThatVersion() throws IOException {
        parentManaging("<version>${shfmt.version}</version>");

        Finding shfmt = only("shfmt.version");

        assertThat(shfmt.value())
                .as("exactly the version Spotless compares against")
                .isEqualTo("3.12.0");
        assertThat(shfmt.unknown()).as("read, not guessed").isFalse();
        assertThat(shfmt.file()).as("the pom that pins it").isEqualTo("parent/pom.xml");
        assertThat(shfmt.line())
                .as("the line of the step's version")
                .isEqualTo(
                        lineOf(
                                project(
                                        "parent",
                                        MANAGED.formatted("<version>${shfmt.version}</version>")),
                                "<version>${shfmt.version}</version>"));
    }

    @Test
    void aVersionNothingFillsInIsUnknownAtItsLine() throws IOException {
        parentManaging("<version>${nowhere.set}</version>");

        Finding shfmt = only("shfmt.version");

        assertThat(shfmt.unknown()).as("never a version guessed").isTrue();
        assertThat(shfmt.value()).as("no value to install").isEmpty();
        assertThat(shfmt.line()).as("where the person looks").isPositive();
        assertThat(shfmt.note()).as("what was written").contains("${nowhere.set}");
    }

    @Test
    void aStepNamingNoVersionIsUnknownSinceSpotlessPicksItsOwn() throws IOException {
        parentManaging("");

        Finding shfmt = only("shfmt.version");

        assertThat(shfmt.unknown()).as("Spotless's default is not read").isTrue();
        assertThat(shfmt.note()).as("why it is unknown").contains("names no version");
    }

    @Test
    void aPinOnlyManagedInTheCheckoutIsNamedAsUnplaced() throws IOException {
        f.pom("pom.xml", project("parent", MANAGED.formatted("<version>3.12.0</version>")));

        Detection detection = detect();

        assertThat(detection.findings())
                .as("no build here runs Spotless")
                .noneMatch(x -> x.key().equals("shfmt.version"));
        assertThat(detection.unplaced())
                .as("a pin for builds elsewhere, which the person may want in the image")
                .singleElement()
                .satisfies(
                        u -> {
                            assertThat(u.file()).as("where it stands").isEqualTo("pom.xml");
                            assertThat(u.line()).as("its line").isPositive();
                            assertThat(u.note())
                                    .as("what is pinned and why it is left out")
                                    .contains("shfmt 3.12.0")
                                    .contains("no pom here runs");
                        });
    }
}
