package org.fuin.porelo.ecosystem.flutter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.fuin.porelo.ecosystem.flutter.Fixture.pubspec;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.EcosystemRefused;
import org.fuin.porelo.ecosystem.api.Repository;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Harm prevented: a foreign or broken checkout stops a project's start or gets a wrong answer. */
@Timeout(60)
class FlutterEcosystemTest {
    @TempDir Path root;
    private Fixture f;

    @BeforeEach
    void folders() throws IOException {
        f = new Fixture(root);
    }

    @Test
    void aCheckoutWithoutAPubspecIsNotRecognized() throws IOException {
        f.file("package.json", "{}").file("build/pubspec.yaml", pubspec("^3.4.0"));

        assertThatThrownBy(f::detect)
                .as("no pubspec but in a build's output")
                .isInstanceOfSatisfying(
                        EcosystemRefused.class,
                        e ->
                                assertThat(e.reason())
                                        .as("leaves the checkout to the others")
                                        .isEqualTo(EcosystemRefused.Reason.NOT_RECOGNIZED));
    }

    @Test
    void aRootPubspecThatCannotBeReadIsNamed() throws IOException {
        f.file("pubspec.yaml", "name: [\n");

        assertThatThrownBy(f::detect)
                .as("a broken pubspec")
                .isInstanceOfSatisfying(
                        EcosystemRefused.class,
                        e ->
                                assertThat(e.reason())
                                        .as("said, not passed by")
                                        .isEqualTo(EcosystemRefused.Reason.UNREADABLE))
                .hasMessageContaining("pubspec.yaml");
    }

    @Test
    void aMemberTooLargeToReadIsNotedAndTheRestAnswered() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0") + "workspace: [big, broken]\n")
                .file("big/pubspec.yaml", "#".repeat(BoundedFile.BY_HAND + 1))
                .file("broken/pubspec.yaml", "a: b: c\n")
                .file("pubspec.lock", "packages: {\n");

        Detection detection = f.detect();

        assertThat(detection.findings()).as("the root's answer").isNotEmpty();
        assertThat(detection.unplaced())
                .as("each file left out")
                .extracting(one -> one.file())
                .containsExactlyInAnyOrder(
                        "big/pubspec.yaml", "broken/pubspec.yaml", "pubspec.lock");
    }

    @Test
    void aWorkspaceThatNamesItselfEnds() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0") + "workspace: [., one, '**', '[']\n")
                .file("one/pubspec.yaml", pubspec("^3.4.0") + "workspace: [.., '**']\n");

        assertThat(f.keys()).as("read once").contains("dart.version");
    }

    @Test
    void noFileIsWrittenForARepository() {
        assertThat(
                        new FlutterEcosystem()
                                .configure(
                                        List.of(
                                                new Repository(
                                                        "corp", "http://127.0.0.1:9420/corp/"))))
                .as("pub reads no such file")
                .isEmpty();
    }
}
