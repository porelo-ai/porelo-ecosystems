package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.repository;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.EcosystemContracts;
import org.fuin.porelo.ecosystem.api.EcosystemRefused;
import org.junit.jupiter.api.Test;

class MavenEcosystemTest extends DetectionCase {
    /**
     * Harm prevented: Porelo refuses the adapter, never asks it to resolve, or lends its
     * repositories a credential kind the broker cannot send.
     */
    @Test
    void itDescribesTheBuildToolServiceWithEveryFunctionItServes() {
        Map<String, Object> described =
                new MavenEcosystem().describe().checked(EcosystemContracts.KNOWN).asMap();

        assertThat(described)
                .as("what Porelo reads before it calls the adapter")
                .isEqualTo(
                        Map.of(
                                "adapter",
                                "maven",
                                "services",
                                List.of(
                                        Map.of(
                                                "name",
                                                "build-tool",
                                                "contract",
                                                "Ecosystem",
                                                "version",
                                                "7.0",
                                                "functions",
                                                List.of(
                                                        "detect",
                                                        "configure",
                                                        "resolve",
                                                        "offered-credentials",
                                                        "offered-secret"),
                                                "credentialKinds",
                                                List.of("basic", "header")))));
    }

    /** Harm prevented: Porelo offers an adapter for a directory that holds nothing of its tool. */
    @Test
    void aDirectoryWithoutAPomIsNotRecognized() {
        assertThatThrownBy(this::detect)
                .as("the contract tells this apart from an empty answer")
                .isInstanceOfSatisfying(
                        EcosystemRefused.class,
                        e ->
                                assertThat(e.reason())
                                        .isEqualTo(EcosystemRefused.Reason.NOT_RECOGNIZED));
    }

    /**
     * Harm prevented: settings that do not parse either stop the whole answer, or are taken for
     * settings naming nothing, or leak what they hold into the answer.
     */
    @Test
    void settingsThatDoNotParseAreWarnedOfAndTheRestIsAnswered() throws IOException {
        f.pom("pom.xml", project("child", repository("corp", "https://nexus.example.org/m")))
                .settings(
                        """
                        <settings>
                          <mirrors><mirror><id>hidden</id><mirrorOf>*</mirrorOf><url>https://hidden.example.org/m</url></mirror></mirrors>
                          <servers xmlns=http://maven.apache.org/SETTINGS/1.1.0>
                        </settings>
                        """);

        Detection detection = detect();

        assertThat(detection.unplaced())
                .singleElement()
                .satisfies(x -> assertThat(x.file()).isEqualTo(".m2/settings.xml"))
                .satisfies(x -> assertThat(x.failure()).as("Maven stops on it").isTrue())
                .satisfies(x -> assertThat(x.note()).as("where to look").contains("line 3"));
        assertThat(detection.findings())
                .as("the rest of the checkout is still answered")
                .anyMatch(x -> x.key().equals("host.nexus.example.org"));
        assertThat(detection.findings())
                .as("nothing the unread file holds reaches the answer")
                .noneMatch(x -> (x.key() + x.value() + x.note()).contains("hidden"));
    }

    /**
     * Harm prevented: a bumped Maven adds a type, and the executable fails on the first pom using
     * it.
     */
    @Test
    void everyModelTypeIsRegisteredForReflection() throws Exception {
        String metadata =
                new String(
                        getClass()
                                .getResourceAsStream(
                                        "/META-INF/native-image/org.fuin.porelo/porelo-ecosystem-maven/reachability-metadata.json")
                                .readAllBytes(),
                        java.nio.charset.StandardCharsets.UTF_8);
        java.net.URL model =
                org.apache.maven.model.Model.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation();

        try (java.util.zip.ZipFile jar =
                new java.util.zip.ZipFile(Path.of(model.toURI()).toFile())) {
            List<String> types =
                    jar.stream()
                            .map(java.util.zip.ZipEntry::getName)
                            .filter(n -> n.matches("org/apache/maven/model/[A-Z][A-Za-z]*\\.class"))
                            .map(n -> n.replace('/', '.').replace(".class", ""))
                            .toList();

            assertThat(types).as("the jar's types were found").hasSizeGreaterThan(40);
            assertThat(types)
                    .as("a pom's ${project.…} walks them by reflection")
                    .allMatch(t -> metadata.contains("\"" + t + "\""), "registered");
        }
    }
}
