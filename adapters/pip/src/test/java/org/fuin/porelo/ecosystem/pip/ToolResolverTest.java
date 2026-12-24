package org.fuin.porelo.ecosystem.pip;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;

/** Harm prevented: an image is built with another tool than the one asked, or an unchecked one. */
class ToolResolverTest {
    private static final String PYTHONS =
            "https://github.com/astral-sh/python-build-standalone/releases/";
    private static final String UVS = "https://github.com/astral-sh/uv/releases/";
    private static final String A = "a".repeat(64);
    private static final String B = "b".repeat(64);
    private static final String SUMS =
            """
            %1$s  cpython-3.13.18+20261215-x86_64-unknown-linux-gnu-install_only_stripped.tar.gz
            %2$s  cpython-3.15.3+20261215-x86_64-unknown-linux-gnu-install_only_stripped.tar.gz
            %3$s  cpython-3.15.4+20261215-aarch64-unknown-linux-gnu-install_only_stripped.tar.gz
            %3$s  cpython-3.15.5+20261215-x86_64-unknown-linux-gnu-freethreaded+pgo+lto-full.tar.zst
            %3$s  cpython-3.16.0a3+20261215-x86_64-unknown-linux-gnu-install_only_stripped.tar.gz
            """
                    .formatted(A, B, "c".repeat(64));

    private final Map<String, String> vendor =
            new LinkedHashMap<>(
                    Map.of(
                            PYTHONS + "latest/download/SHA256SUMS",
                            SUMS,
                            UVS + "latest/download/dist-manifest.json",
                            manifest("0.11.2", A),
                            UVS + "download/0.9.1/dist-manifest.json",
                            manifest("0.9.1", B)));

    @Test
    void theNewestStablePythonOfTheRangeIsFetchedAndChecked() {
        List<Finding> all = resolve("python.version", ">=3.13");

        assertThat(Checkout.one(all, "python.version").value())
                .as("no pre-release, no other machine's")
                .isEqualTo("3.15.3");
        assertThat(Checkout.one(all, "run.1-python").value())
                .as("from the release it stands in, against its digest")
                .contains(
                        PYTHONS + "download/20261215/cpython-3.15.3%2B20261215-x86_64-",
                        B + "  /tmp/python.tgz' | sha256sum -c -",
                        "ln -sf /opt/python/bin/* /usr/local/bin/");
    }

    @Test
    void aPinnedPatchGetsTheNewestOneOfItsSeries() {
        String asked = VersionRange.of("==3.13.2").orNewerPatch().written();

        assertThat(Checkout.one(resolve("python.version", asked), "python.version").value())
                .as("the only patch the release holds")
                .isEqualTo("3.13.18");
    }

    @Test
    void aPythonTheVendorDoesNotHaveIsUnknownAndNothingIsInstalled() {
        assertThat(resolve("python.version", "==3.8.*"))
                .as("one finding, no image line")
                .singleElement()
                .satisfies(
                        one -> {
                            assertThat(one.unknown()).as("unknown").isTrue();
                            assertThat(one.value()).as("no value").isEmpty();
                            assertThat(one.note()).as("what was asked").contains("==3.8.*");
                        });
    }

    @Test
    void uvIsTheNewestOrTheOnePinned() {
        List<Finding> newest = resolve("uv.version", "");
        List<Finding> pinned = resolve("uv.version", "==0.9.1");

        assertThat(Checkout.one(newest, "run.2-uv").value())
                .as("the newest, its programs linked from its own folder")
                .contains(
                        UVS + "download/0.11.2/uv-x86_64-unknown-linux-gnu.tar.gz",
                        A,
                        "ln -sf /opt/uv/uv /opt/uv/uvx /usr/local/bin/");
        assertThat(Checkout.one(pinned, "run.2-uv").value())
                .as("the pinned one from its own release")
                .contains(UVS + "download/0.9.1/", B);
    }

    @Test
    void aUvTheProjectRefusesOrThatIsNotReadIsUnknown() {
        assertThat(resolve("uv.version", "<0.10"))
                .as("the newest is not allowed")
                .singleElement()
                .satisfies(one -> assertThat(one.note()).contains("the newest is 0.11.2"))
                .satisfies(one -> assertThat(one.unknown()).isTrue());
        assertThat(resolve("uv.version", "a || b"))
                .as("no specifier")
                .singleElement()
                .satisfies(one -> assertThat(one.unknown()).isTrue());
    }

    /** Harm prevented: what a vendor's answer holds becomes a line a build runs as root. */
    @Test
    void aManifestOfAnotherShapeInstallsNothing() {
        for (String broken :
                List.of(
                        "no json",
                        "{}",
                        manifest("0.11.2", "'; echo marker"),
                        manifest("0.11.2'; echo marker", A))) {
            vendor.put(UVS + "latest/download/dist-manifest.json", broken);

            assertThat(resolve("uv.version", ""))
                    .as("unknown for %s", broken)
                    .singleElement()
                    .satisfies(one -> assertThat(one.unknown()).isTrue())
                    .satisfies(one -> assertThat(one.toString()).doesNotContain("marker"));
        }
    }

    private List<Finding> resolve(String key, String value) {
        Finding asked =
                new Finding(
                        Finding.Part.TOOLS,
                        key,
                        value,
                        "pyproject.toml",
                        3,
                        Finding.Origin.CHECKOUT,
                        false,
                        "what Detect said");
        return new ToolResolver((route, uri) -> answer(uri)).resolve(List.of(asked));
    }

    private String answer(URI uri) throws IOException {
        String text = vendor.get(uri.toString());
        if (text == null) {
            throw new IOException("nothing at " + uri);
        }
        return text;
    }

    private static String manifest(String version, String digest) {
        return """
               {"announcement_tag": "%s", "artifacts": {"uv-x86_64-unknown-linux-gnu.tar.gz":
                 {"checksums": {"sha256": "%s"}}}}
               """
                .formatted(version, digest);
    }
}
