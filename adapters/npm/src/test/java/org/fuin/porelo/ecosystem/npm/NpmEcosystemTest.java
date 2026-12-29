package org.fuin.porelo.ecosystem.npm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.fuin.porelo.ecosystem.api.EcosystemRefused;
import org.fuin.porelo.ecosystem.shared.Vendors;
import org.fuin.porelo.wire.LimitFactors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Harm prevented: a checkout of another tool is claimed, or a broken one ends in a crash. */
class NpmEcosystemTest {
    private static final Path NOWHERE = Path.of("/nowhere");

    @TempDir Path root;

    @Test
    void aFolderWithoutItsManifestIsNotRecognized() throws IOException {
        Fixture f = new Fixture(root).write("sub/package.json", "{}");

        assertThatThrownBy(f::detect)
                .isInstanceOfSatisfying(
                        EcosystemRefused.class,
                        e ->
                                assertThat(e.reason())
                                        .isEqualTo(EcosystemRefused.Reason.NOT_RECOGNIZED));
    }

    @Test
    void aManifestThatCannotBeReadIsNamedWithoutWhatItHolds() throws IOException {
        Fixture f = new Fixture(root).write("package.json", "{\n \"a\": s3cret");
        assertRefused(f);

        Files.write(f.checkout.resolve("package.json"), new byte[2 * 1024 * 1024]);
        assertRefused(f);
    }

    private static void assertRefused(Fixture f) {
        assertThatThrownBy(f::detect)
                .isInstanceOfSatisfying(
                        EcosystemRefused.class,
                        e -> {
                            assertThat(e.reason()).isEqualTo(EcosystemRefused.Reason.UNREADABLE);
                            assertThat(e.detail()).startsWith("package.json ");
                            assertThat(e.detail()).doesNotContain("s3cret");
                        });
    }

    /** Harm prevented: behind a proxy or on a slow network, no lookup reaches a vendor. */
    @Test
    void theProxiesAndLimitsPoreloPassesReachTheVendorsClientAndNothingElse() {
        Map<String, String> environment =
                Map.of(
                        "HTTPS_PROXY", "http://proxy.example.org:3128",
                        "NODE_AUTH_TOKEN", "never-passed");
        LimitFactors slow = LimitFactors.parse("services=3");
        List<Object> handed = new ArrayList<>();

        new NpmEcosystem(
                        new Vendors(
                                environment::get,
                                (proxies, limits) -> {
                                    handed.add(proxies);
                                    handed.add(limits);
                                    return (route, uri) -> {
                                        throw new IOException("offline");
                                    };
                                },
                                LimitFactors.DEFAULT))
                .withLimits(slow)
                .resolve(NOWHERE, NOWHERE, List.of(Fixture.finding(NodeNeed.KEY, "24")), List.of())
                .findings();

        assertThat(handed)
                .containsExactly(Map.of("HTTPS_PROXY", "http://proxy.example.org:3128"), slow);
    }
}
