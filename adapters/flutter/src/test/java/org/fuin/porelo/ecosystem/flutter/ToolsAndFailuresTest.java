package org.fuin.porelo.ecosystem.flutter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.ProjectKind;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.api.ToolAsk;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.fuin.porelo.ecosystem.shared.Processor;
import org.fuin.porelo.ecosystem.shared.Tools;
import org.fuin.porelo.ecosystem.shared.VendorFetch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Harm prevented: a person starts with a tool missing or another than asked, and is not told. */
class ToolsAndFailuresTest {
    private static final VendorFetch OFFLINE =
            (route, uri) -> {
                throw new IOException("offline");
            };
    private static final VendorFetch VENDORS =
            (route, uri) -> {
                String address = uri.toString();
                if (address.endsWith("releases_linux.json")) {
                    return """
                           {"releases": [{"channel": "stable", "version": "3.38.10",
                             "dart_sdk_version": "3.10.9", "dart_sdk_arch": "x64",
                             "archive": "stable/linux/f.tar.xz", "sha256": "%s"}]}
                           """
                            .formatted("a".repeat(64));
                }
                if (address.endsWith(".sha256sum")) {
                    return "b".repeat(64) + " *dart.zip";
                }
                return "{\"prefixes\": [\"channels/stable/release/3.9.0/\"]}";
            };
    private static final String APP =
            """
            name: some
            environment:
              sdk: ^3.4.0
              flutter: ">=3.22.0"
            dependencies:
              flutter:
                sdk: flutter
            """;

    @TempDir Path root;
    private Fixture f;

    @BeforeEach
    void fixture() throws IOException {
        f = new Fixture(root);
    }

    private List<Tool> resolved(VendorFetch vendors) {
        Detection before = f.detect();
        return new SdkResolver(vendors).resolve(before.findings(), before.tools()).tools();
    }

    @Test
    void flutterBringsItsDartAndBothKeepWhatIsAsked() throws IOException {
        f.file("pubspec.yaml", APP);

        assertThat(f.detect().kind()).isEqualTo(new ProjectKind("flutter", "Flutter"));
        assertThat(f.detect().tools())
                .extracting(Tool::key, Tool::version, Tool::failure)
                .containsExactly(
                        tuple("flutter", "", Tools.NOT_LOOKED_UP),
                        tuple("dart", "", Tools.NOT_LOOKED_UP));
        List<Tool> after = resolved(VENDORS);
        assertThat(after)
                .extracting(Tool::key, one -> one.asks().getFirst().value())
                .containsExactly(tuple("flutter", ">=3.22.0"), tuple("dart", "^3.4.0"));
        if (Processor.here() == Processor.ARM64) {
            assertThat(after)
                    .allSatisfy(one -> assertThat(one.version()).isEmpty())
                    .allSatisfy(one -> assertThat(one.failure()).contains("arm64"));
        } else {
            assertThat(after)
                    .extracting(Tool::version, Tool::failure)
                    .containsExactly(tuple("3.38.10", ""), tuple("3.10.9", ""));
            assertThat(after)
                    .allSatisfy(one -> assertThat(one.findings()).contains("run.2-flutter"));
        }
    }

    @Test
    void dartAloneIsAKindOfItsOwn() throws IOException {
        f.file("pubspec.yaml", Fixture.pubspec("^3.4.0"));

        assertThat(f.detect().kind()).isEqualTo(new ProjectKind("dart", "Dart"));
        assertThat(resolved(VENDORS))
                .singleElement()
                .satisfies(one -> assertThat(one.version()).isEqualTo("3.9.0"))
                .satisfies(one -> assertThat(one.failure()).isEmpty())
                .satisfies(
                        one ->
                                assertThat(one.asks())
                                        .extracting(ToolAsk::value, ToolAsk::line)
                                        .containsExactly(tuple("^3.4.0", 3)));
    }

    @Test
    void aVendorWithoutAnAnswerIsAFailureOfBoth() throws IOException {
        f.file("pubspec.yaml", APP);

        assertThat(resolved(OFFLINE))
                .hasSize(2)
                .allSatisfy(one -> assertThat(one.failure()).contains("was asked", "offline"))
                .allSatisfy(one -> assertThat(one.asks()).hasSize(1));
    }

    @Test
    void whatNoVersionMeetsIsAFailureBeforeAndAfterTheLookup() throws IOException {
        f.file("pubspec.yaml", APP).file(".fvmrc", "{\"flutter\": \"3.7.0\"}");

        assertThat(f.detect().tools())
                .allSatisfy(one -> assertThat(one.failure()).contains("no version meets both"));
        assertThat(resolved(VENDORS)).isEqualTo(f.detect().tools());
        assertThat(f.detect().tools().getFirst().asks())
                .as("each place, as it writes it")
                .extracting(ToolAsk::value)
                .containsExactly(">=3.22.0", "3.7.0");
    }

    @Test
    void anUnreadLockIsAFailureAndALineLeftOutARemark() throws IOException {
        f.file("pubspec.yaml", APP).file("pubspec.lock", "a: [");
        assertThat(f.detect().unplaced()).extracting(Unplaced::failure).containsExactly(true);

        f.file("pubspec.yaml", APP + "workspace: [b]\n")
                .file("pubspec.lock", "packages: {}")
                .file("b/pubspec.yaml", Fixture.pubspec("TEMPLATE"));
        assertThat(f.detect().unplaced()).extracting(Unplaced::failure).containsExactly(false);
    }
}
