package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Harm prevented: a person does not learn that a build starts containers, or is told so wrongly.
 */
class AContainerStartingBuildTest extends DetectionCase {
    private static final String TESTCONTAINERS =
            """
            <dependencies><dependency>
              <groupId>org.testcontainers</groupId><artifactId>postgresql</artifactId>
              <version>1.20.0</version><scope>test</scope>
            </dependency></dependencies>
            """;

    @Test
    void testcontainersIsNamedAsWhatStartsContainers() throws IOException {
        f.pom("pom.xml", project("child", TESTCONTAINERS));

        assertThat(detect().unplaced())
                .as("the person reads it before starting, with where it stands")
                .singleElement()
                .satisfies(
                        u -> {
                            assertThat(u.file()).as("where it stands").isEqualTo("pom.xml");
                            assertThat(u.line()).as("its line, not the pom's").isEqualTo(7);
                            assertThat(u.note())
                                    .as("what starts them, and nothing a task cannot do")
                                    .contains("Testcontainers")
                                    .contains("start containers")
                                    .doesNotContain("support", "-DskipTests");
                        });
    }

    @ParameterizedTest
    @CsvSource({
        "io.fabric8, docker-maven-plugin",
        "com.spotify, dockerfile-maven-plugin",
        "org.eclipse.jkube, kubernetes-maven-plugin",
        "org.eclipse.jkube, openshift-maven-plugin",
        "io.fabric8, fabric8-maven-plugin"
    })
    void aPluginThatStartsContainersIsNamed(String group, String artifact) throws IOException {
        f.pom("pom.xml", project("child", plugin(group, artifact, "")));

        assertThat(detect().unplaced())
                .as("the person reads it before starting")
                .singleElement()
                .satisfies(
                        u -> {
                            assertThat(u.note())
                                    .as("what starts them, and nothing a task cannot do")
                                    .contains(artifact)
                                    .contains("containers")
                                    .doesNotContain("support", "porelo.yml");
                            assertThat(u.file()).as("where it stands").isEqualTo("pom.xml");
                            assertThat(u.line()).as("its line, not the pom's").isEqualTo(7);
                        });
    }

    @ParameterizedTest
    @CsvSource({
        "io.fabric8, docker-maven-plugin",
        "com.spotify, dockerfile-maven-plugin",
        "org.eclipse.jkube, kubernetes-maven-plugin",
        "org.eclipse.jkube, openshift-maven-plugin",
        "io.fabric8, fabric8-maven-plugin"
    })
    void aPluginWhoseImagesAreNotReadIsUnknownAtItsPlace(String group, String artifact)
            throws IOException {
        f.pom("pom.xml", project("child", plugin(group, artifact, "")));

        assertThat(only("container"))
                .as("it starts some, and none is guessed")
                .satisfies(
                        x -> {
                            assertThat(x.unknown()).as("not read").isTrue();
                            assertThat(x.line()).as("where it stands").isEqualTo(7);
                            assertThat(x.note()).as("by what").contains(artifact);
                        });
    }

    @ParameterizedTest
    @CsvSource({"io.fabric8, docker-maven-plugin", "com.spotify, dockerfile-maven-plugin"})
    void noContainerClientIsInstalledWithNoDaemonToReach(String group, String artifact)
            throws IOException {
        f.pom("pom.xml", project("child", plugin(group, artifact, "")));

        assertThat(detect().findings())
                .as("a client alone would look as if the build could run")
                .noneMatch(x -> x.key().equals("package.docker"));
    }

    @Test
    void jibIsNotWarnedOfAsItNeedsNoDaemon() throws IOException {
        f.pom(
                "pom.xml",
                project("child", plugin("com.google.cloud.tools", "jib-maven-plugin", "")));

        assertThat(detect().unplaced()).as("it builds an image without one").isEmpty();
    }

    @Test
    void aPluginOnlyManagedIsNotWarnedOf() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                        <build><pluginManagement><plugins><plugin>
                          <groupId>io.fabric8</groupId><artifactId>docker-maven-plugin</artifactId>
                        </plugin></plugins></pluginManagement></build>
                        """));

        assertThat(detect().unplaced()).as("no build runs it").isEmpty();
    }

    @Test
    void aTestcontainersDependencyOnlyManagedIsNotWarnedOf() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "<dependencyManagement>" + TESTCONTAINERS + "</dependencyManagement>"));

        assertThat(detect().unplaced()).as("nothing uses it").isEmpty();
    }

    @Test
    void aPomWarnsOnceHoweverManyArtifactsItHolds() throws IOException {
        String dependencies =
                """
                <dependencies>
                  <dependency><groupId>org.testcontainers</groupId><artifactId>a</artifactId>
                    <version>1</version><scope>test</scope></dependency>
                  <dependency><groupId>org.testcontainers</groupId><artifactId>b</artifactId>
                    <version>1</version><scope>test</scope></dependency>
                </dependencies>
                """;
        f.pom("pom.xml", project("child", "<modules><module>m</module></modules>"))
                .pom("m/pom.xml", project("m", dependencies));

        assertThat(detect().unplaced())
                .as("one line per pom, not one per artifact")
                .singleElement()
                .satisfies(u -> assertThat(u.file()).as("the pom").isEqualTo("m/pom.xml"));
    }

    @Test
    void aModuleWithItsOwnIsNamedBesideWhatItInherits() throws IOException {
        f.pom("pom.xml", project("child", "<modules><module>m</module></modules>" + TESTCONTAINERS))
                .pom(
                        "m/pom.xml",
                        """
                        <project>
                          <modelVersion>4.0.0</modelVersion>
                          <parent>
                            <groupId>org.example</groupId><artifactId>child</artifactId>
                            <version>1</version>
                          </parent>
                          <artifactId>m</artifactId>
                          <dependencies><dependency>
                            <groupId>org.testcontainers</groupId><artifactId>kafka</artifactId>
                            <version>1</version><scope>test</scope>
                          </dependency></dependencies>
                        </project>
                        """);

        assertThat(detect().unplaced())
                .as("the inherited one comes first and must not hide the module's own")
                .extracting(u -> u.file())
                .containsExactlyInAnyOrder("pom.xml", "m/pom.xml");
    }

    @Test
    void aBomStartsNothing() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                        <dependencies><dependency>
                          <groupId>org.testcontainers</groupId>
                          <artifactId>testcontainers-bom</artifactId>
                          <version>1</version><type>pom</type><scope>test</scope>
                        </dependency></dependencies>
                        """));

        assertThat(detect().unplaced()).as("it only names versions").isEmpty();
    }
}
