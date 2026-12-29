package org.fuin.porelo.ecosystem.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: an example's window is proposed as the program's, or the program's is not. */
class NotTheProgramTest {
    private static final Path CHECKOUT = Path.of("/home/me/tests/demo");

    @ParameterizedTest
    @ValueSource(
            strings = {
                "example",
                "Examples/a",
                "example_app",
                "a/demos",
                "swing-demo",
                "samples",
                "test/a",
                "a/tests",
                "test_apps/a",
                "it-test",
                "__tests__",
                "e2e",
                "a/fixtures/b",
                "docs",
                "doc",
                "benchmark",
                "tutorials"
            })
    void theseAreNotTheProgram(String folder) {
        assertThat(NotTheProgram.holds(CHECKOUT, CHECKOUT.resolve(folder))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "app", "latest", "contest", "docker", "attestation", "testbed"})
    void theseMayBe(String folder) {
        assertThat(NotTheProgram.holds(CHECKOUT, CHECKOUT.resolve(folder)))
                .as("the checkout's own path says nothing")
                .isFalse();
    }
}
