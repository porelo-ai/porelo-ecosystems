package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.VendorHttp;
import org.fuin.porelo.ecosystem.shared.Vendors;
import org.fuin.porelo.forge.http.HttpObserver;
import org.fuin.porelo.wire.LimitFactors;
import org.junit.jupiter.api.Test;

/** What {@code Resolve} hands the vendors' client, and what it answers when that cannot start. */
class MavenEcosystemResolveTest {
    private static final Path NOWHERE = Path.of("/nowhere");

    private static final List<Finding> ASKED =
            List.of(
                    new Finding(
                            Finding.Part.TOOLS,
                            "package.maven",
                            "maven",
                            "pom.xml",
                            3,
                            Finding.Origin.CHECKOUT,
                            false,
                            "what Detect said"));

    /** Harm prevented: a slow network is met by a new build rather than by one setting. */
    @Test
    void theFactorsPoreloHandsOnReachTheVendorsClient() {
        LimitFactors slow = LimitFactors.parse("services=3");
        List<LimitFactors> handed = new ArrayList<>();

        new MavenEcosystem(
                        new Vendors(
                                name -> null,
                                (proxies, limits) -> {
                                    handed.add(limits);
                                    return (route, uri) -> {
                                        throw new IOException("offline");
                                    };
                                },
                                LimitFactors.DEFAULT))
                .withLimits(slow)
                .resolve(NOWHERE, NOWHERE, ASKED, List.of())
                .findings();

        assertThat(handed).as("as --limits named them").containsExactly(slow);
    }

    /** Harm prevented: behind a proxy, no lookup ever reaches a vendor. */
    @Test
    void theProxyVariablesPoreloPassesReachTheVendorsClientAndNothingElse() {
        Map<String, String> proxies =
                Map.of(
                        "HTTP_PROXY", "http://a.example.org:3128",
                        "HTTPS_PROXY", "http://b.example.org:3128",
                        "NO_PROXY", ".c.example.org",
                        "http_proxy", "http://d.example.org:3128",
                        "https_proxy", "http://e.example.org:3128",
                        "no_proxy", ".f.example.org");
        Map<String, String> environment = new java.util.HashMap<>(proxies);
        environment.put("GITHUB_TOKEN", "never-passed");
        List<Map<String, String>> handed = new ArrayList<>();

        new MavenEcosystem(
                        new Vendors(
                                environment::get,
                                (given, limits) -> {
                                    handed.add(given);
                                    return (route, uri) -> {
                                        throw new IOException("offline");
                                    };
                                },
                                LimitFactors.DEFAULT))
                .resolve(NOWHERE, NOWHERE, ASKED, List.of())
                .findings();

        assertThat(handed)
                .as("the proxy settings, as they stand in the environment")
                .containsExactly(proxies);
    }

    /** Harm prevented: a proxy's password in the draft, or no answer at all. */
    @Test
    void aProxyThatCannotBeReadLeavesTheToolAsDetectedAndSaysWhyWithoutItsValue() {
        Map<String, String> environment = Map.of("HTTPS_PROXY", "http://user:s3cret@pro xy:1");

        List<Finding> answered =
                new MavenEcosystem(
                                new Vendors(
                                        environment::get,
                                        (proxies, limits) ->
                                                new VendorHttp(
                                                        "porelo-ecosystem-maven",
                                                        proxies,
                                                        limits,
                                                        HttpObserver.NONE),
                                        LimitFactors.DEFAULT))
                        .resolve(NOWHERE, NOWHERE, ASKED, List.of())
                        .findings();

        assertThat(answered)
                .as("the package stays, so the project still gets a Maven")
                .singleElement()
                .satisfies(
                        f -> {
                            assertThat(f.value()).as("as detected").isEqualTo("maven");
                            assertThat(f.note())
                                    .as("why nothing was found")
                                    .contains("HTTPS_PROXY could not be read");
                        });
        assertThat(answered.toString()).as("the password").doesNotContain("s3cret");
    }
}
