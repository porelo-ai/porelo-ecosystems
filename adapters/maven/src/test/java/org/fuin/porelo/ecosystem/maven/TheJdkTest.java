package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.properties;

import java.io.IOException;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Harm prevented: the image holds another JDK than the one the build compiles for. */
class TheJdkTest extends DetectionCase {
    private static final String GRAAL =
            "https://github.com/graalvm/graalvm-ce-builds/releases/download/graal-%s/"
                    + "graalvm-community-jdk-25i6-25.0.5.1_%s";

    /** Harm prevented: the task builds with another JDK than the one the checkout pins. */
    @Test
    void aJdkThePomPinsIsNamedWithItsDigest() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                          <properties>
                            <g.version>25.6.5.1</g.version>
                            <g.url>%s</g.url>
                            <g.sha256>
                              %s
                            </g.sha256>
                            <g.windows.url>%s</g.windows.url>
                            <g.windows.sha256>%s</g.windows.sha256>
                          </properties>
                        """
                                .formatted(
                                        GRAAL.formatted("${g.version}", "linux-x64_bin.tar.gz"),
                                        "C".repeat(64),
                                        GRAAL.formatted("${g.version}", "windows-x64_bin.zip"),
                                        "d".repeat(64))));

        Detection detection = detect();

        assertThat(detection.findings())
                .as("the address filled in, the digest as sha256sum reads it, one pin only")
                .filteredOn(x -> x.key().startsWith("jdk.pin."))
                .singleElement()
                .satisfies(
                        pin -> {
                            assertThat(pin.key()).isEqualTo("jdk.pin.g");
                            assertThat(pin.value())
                                    .isEqualTo(
                                            GRAAL.formatted("25.6.5.1", "linux-x64_bin.tar.gz")
                                                    + " "
                                                    + "c".repeat(64));
                            assertThat(pin.line()).as("the address's line").isPositive();
                        });
        assertThat(detection.unplaced()).as("another platform's pin is no JDK here").isEmpty();
    }

    @Test
    void aPomsPinForArm64IsReadBesideTheOneForX64() throws IOException {
        String x64 = GRAAL.formatted("25.6.5.1", "linux-x64_bin.tar.gz");
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                          <properties>
                            <g.url>%s</g.url>
                            <g.sha256>%s</g.sha256>
                            <g.arm64.url>%s</g.arm64.url>
                            <g.arm64.sha256>%s</g.arm64.sha256>
                          </properties>
                        """
                                .formatted(
                                        x64,
                                        "c".repeat(64),
                                        x64.replace("x64", "aarch64"),
                                        "d".repeat(64))));

        assertThat(detect().findings())
                .extracting(Finding::key)
                .as("both, for the resolver to join")
                .contains("jdk.pin.g", "jdk.pin.g.arm64");
    }

    /** Harm prevented: a pin the adapter cannot take goes unsaid, and another JDK is taken. */
    @Test
    void aJdkPinWithoutADigestIsNamed() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        properties(
                                "t.url",
                                "https://github.com/adoptium/temurin21-binaries/releases/download/"
                                        + "jdk-21.0.4%2B7/OpenJDK21U-jdk_x64_linux_hotspot_21.0.4_7.tar.gz")));

        Detection detection = detect();

        assertThat(detection.findings()).noneMatch(x -> x.key().startsWith("jdk.pin."));
        assertThat(detection.unplaced())
                .as("named with its property, file and line")
                .singleElement()
                .satisfies(u -> assertThat(u.note()).contains("t.url").contains("digest"));
    }

    @ParameterizedTest
    @CsvSource({
        "maven.compiler.release, 25, 25",
        "maven.compiler.target, 17, 17",
        "maven.compiler.source, 1.8, 8",
        "java.version, 21, 21"
    })
    void isReadFromTheProperties(String name, String written, String answered) throws IOException {
        f.pom("pom.xml", project("child", properties(name, written)));

        Finding java = only("maven.java.version");

        assertThat(java.value()).as("as a major version").isEqualTo(answered);
        assertThat(java.part()).isEqualTo(Finding.Part.TOOLS);
        assertThat(java.file()).as("the file a person opens").isEqualTo("pom.xml");
        assertThat(java.line()).as("the property's line").isPositive();
        assertThat(java.origin()).isEqualTo(Finding.Origin.CHECKOUT);
    }

    @Test
    void theCompilersReleaseWinsOverAProperty() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        properties("maven.compiler.release", "25")
                                + plugin(
                                        "org.apache.maven.plugins",
                                        "maven-compiler-plugin",
                                        "<configuration><release>11</release></configuration>")));

        assertThat(only("maven.java.version").value())
                .as("the compiler is told this one")
                .isEqualTo("11");
    }

    @Test
    void aCompilerManagedInAParentStillCounts() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                          <build><pluginManagement><plugins><plugin>
                            <groupId>org.apache.maven.plugins</groupId>
                            <artifactId>maven-compiler-plugin</artifactId>
                            <configuration><release>21</release></configuration>
                          </plugin></plugins></pluginManagement></build>
                        """));

        assertThat(only("maven.java.version").value())
                .as("every jar build uses the compiler without listing it")
                .isEqualTo("21");
    }

    @Test
    void theHighestOfAllModulesIsAnswered() throws IOException {
        f.pom(
                        "pom.xml",
                        project(
                                "root",
                                properties("maven.compiler.release", "17")
                                        + "<modules><module>a</module></modules>"))
                .pom("a/pom.xml", project("a", properties("maven.compiler.release", "25")));

        assertThat(only("maven.java.version").value())
                .as("only that JDK builds both")
                .isEqualTo("25");
    }

    @Test
    void anEnforcerOnlyManagedAsksNothing() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                          <build><pluginManagement><plugins><plugin>
                            <groupId>org.apache.maven.plugins</groupId>
                            <artifactId>maven-enforcer-plugin</artifactId>
                            <configuration><rules><requireJavaVersion>
                              <version>[17,)</version>
                            </requireJavaVersion></rules></configuration>
                          </plugin></plugins></pluginManagement></build>
                        """));

        assertThat(detect().findings())
                .as("no build runs it, unlike the compiler")
                .noneMatch(x -> x.key().equals("maven.java.version"));
    }

    @Test
    void onlyAnEnforcerRuleIsReadForItsLowest() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.apache.maven.plugins",
                                "maven-enforcer-plugin",
                                """
                                <configuration><rules><requireJavaVersion>
                                  <version>[17,)</version>
                                </requireJavaVersion></rules></configuration>
                                """)));

        assertThat(only("maven.java.version").value()).as("the range's start").isEqualTo("17");
    }

    @Test
    void aVersionFromTheMachineIsUnknownAndNamed() throws IOException {
        f.pom("pom.xml", project("child", properties("maven.compiler.release", "${env.JDK}")));

        Finding java = only("maven.java.version");

        assertThat(java.unknown()).as("never guessed").isTrue();
        assertThat(java.value()).isEmpty();
        assertThat(java.note()).as("what to look at").contains("${env.JDK}");
    }

    @Test
    void nothingNamedAnswersNothing() throws IOException {
        f.pom("pom.xml", project("child", ""));

        assertThat(detect().findings())
                .as("no version is made up")
                .noneMatch(x -> x.key().equals("maven.java.version"));
    }
}
