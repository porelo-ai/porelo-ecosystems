package org.fuin.porelo.ecosystem.npm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.EcosystemRefused;
import org.fuin.porelo.ecosystem.api.Extension;
import org.fuin.porelo.ecosystem.api.File;
import org.fuin.porelo.ecosystem.api.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Harm prevented: a task's npm cannot reach what the broker serves it. */
class ConfigureTest {
    private static final Repository DEFAULT = new Repository("npm", "http://127.0.0.1:9421/npm/");
    private static final Repository CORP = new Repository("corp", "http://127.0.0.1:9421/corp/");

    private static List<File> files(List<Repository> repositories, Map<String, Object> block) {
        return new NpmEcosystem().configure(repositories, new Extension(block));
    }

    @Test
    void noRepositoryNeedsNoFile() {
        assertThat(new NpmEcosystem().configure(List.of())).isEmpty();
    }

    @Test
    void eachRegistryIsNamedForWhatItServes() {
        assertThat(files(List.of(DEFAULT, CORP), Map.of("scopes", Map.of("corp", "@corp,@x.y"))))
                .containsExactly(
                        new File(
                                ".npmrc",
                                """
                                registry=http://127.0.0.1:9421/npm/
                                @corp:registry=http://127.0.0.1:9421/corp/
                                @x.y:registry=http://127.0.0.1:9421/corp/
                                """,
                                false));
    }

    static Stream<Map<String, Object>> blocksThatDoNotFit() {
        return Stream.of(
                Map.of("scopes", "s3cr3t"),
                Map.of("scopes", Map.of("corp", "s3cr3t")),
                Map.of("scopes", Map.of("corp", "@a\nregistry=s3cr3t")),
                Map.of("scopes", Map.of("other", "@s3cr3t")),
                Map.of("other", "s3cr3t"));
    }

    /** Harm prevented: a block Porelo passes unread changes the task's settings unchecked. */
    @ParameterizedTest
    @MethodSource("blocksThatDoNotFit")
    void aBlockThatDoesNotFitIsRefusedNamingItsKeyButNotItsValue(Map<String, Object> block) {
        assertThatThrownBy(() -> files(List.of(DEFAULT, CORP), block))
                .isInstanceOfSatisfying(
                        EcosystemRefused.class,
                        e ->
                                assertThat(e.detail())
                                        .contains("extensions.npm")
                                        .doesNotContain("s3cr3t"));
    }

    @Test
    void aSecondDefaultRegistryOrABrokenAddressIsRefused() {
        assertThatThrownBy(() -> files(List.of(DEFAULT, CORP), Map.of()))
                .isInstanceOf(EcosystemRefused.class);
        assertThatThrownBy(
                        () ->
                                files(
                                        List.of(new Repository("npm", "https://x.example/\nx=y")),
                                        Map.of()))
                .isInstanceOf(EcosystemRefused.class);
    }
}
