package org.fuin.porelo.ecosystem.flutter;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.http.HttpHeaders;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.VendorRefused;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Harm prevented: an image gets another SDK than the checkout asks for, or a guessed one. The
 * indexes are shaped as the vendor's were measured.
 */
class SdkResolverTest {
    private static final Place AT = new Place("pubspec.yaml", 3, Origin.CHECKOUT);
    private static final String INDEX =
            "{\"releases\": ["
                    + release("beta", "3.52.0-0.1.pre", "3.15.0 (build 3.15.0-235.1.beta)")
                    + ","
                    + release("stable", "3.38.10", "3.10.9")
                    + ","
                    + release("stable", "3.50.4", "3.14.4")
                    + ","
                    + release("stable", "3.7.0", "2.19.0")
                    + "]}";
    private static final String DARTS =
            "{\"prefixes\": [\"channels/stable/release/3.9.0/\","
                    + "\"channels/stable/release/3.14.5/\","
                    + "\"channels/stable/release/29803/\"]}";

    private static String release(String channel, String version, String dart) {
        return "{\"channel\": \"%s\", \"version\": \"%s\", \"dart_sdk_version\": \"%s\","
                        .formatted(channel, version, dart)
                + "\"dart_sdk_arch\": \"x64\", \"archive\": \"stable/linux/f_%s.tar.xz\","
                        .formatted(version)
                + "\"sha256\": \"%s\"}".formatted("a".repeat(64));
    }

    private static List<Finding> resolve(String index, Finding... asked) {
        return new SdkResolver(
                        (route, uri) -> {
                            String address = uri.toString();
                            if (address.endsWith("releases_linux.json")) {
                                return index;
                            }
                            if (address.endsWith("-arm64-release.zip.sha256sum")) {
                                return "c".repeat(64) + " *dartsdk-linux-arm64-release.zip\n";
                            }
                            if (address.endsWith(".sha256sum")) {
                                return "b".repeat(64) + " *dartsdk-linux-x64-release.zip\n";
                            }
                            if (address.contains("prefix=channels/stable/release/")) {
                                return DARTS;
                            }
                            throw new IOException("not asked: " + uri);
                        })
                .resolve(List.of(asked), List.of())
                .findings();
    }

    private static String line(List<Finding> findings, String key) {
        return findings.stream()
                .filter(f -> f.key().equals(key))
                .map(Finding::value)
                .findFirst()
                .orElse("");
    }

    @ParameterizedTest
    @CsvSource({
        "any, >=2.18.0 <4.0.0, 3.50.4",
        "any, >=3.0.0 <3.11.0, 3.38.10",
        ">=3.0.0 <3.8.0, any, 3.7.0",
        "3.38.10, any, 3.38.10",
    })
    void theNewestStableFlutterBothRangesAllow(String flutter, String dart, String expected) {
        List<Finding> all =
                resolve(
                        INDEX,
                        Answers.tool("flutter.version", flutter, AT, "asked"),
                        Answers.tool("dart.version", dart, AT, "asked"));

        assertThat(line(all, "run.2-flutter"))
                .as("the release of the index with its digest")
                .contains("f_" + expected + ".tar.xz'", "a".repeat(64));
        assertThat(line(all, "run.3-flutter-folder"))
                .as("git trusts the folder")
                .contains("safe.directory /opt/flutter");
        assertThat(all.getFirst().note()).as("what was chosen").contains("Flutter " + expected);
        assertThat(all.getFirst().value()).as("what was asked stays").isEqualTo(flutter);
        assertThat(all)
                .extracting(Finding::key)
                .as("what unpacks it, and what its tool needs")
                .contains("package.xz-utils", "package.unzip")
                .doesNotContain("run.2-dart");
    }

    @Test
    void aPureDartPackageGetsTheNewestDart() {
        List<Finding> all = resolve(INDEX, Answers.tool("dart.version", "^3.4.0", AT, "asked"));

        assertThat(line(all, "run.2-dart"))
                .as("the newest by number, not by name, with its digest")
                .contains("release/3.14.5/sdk/dartsdk-linux-x64-release.zip'", "b".repeat(64));
        assertThat(all.getFirst().note())
                .as("that it was chosen, and which")
                .contains("Dart 3.14.5", "newest stable release that fits");
        assertThat(line(all, "package.unzip")).as("what unpacks it").isEqualTo("unzip");
    }

    /** Harm prevented: one committed file serves half of a team, or checks the wrong digest. */
    @Test
    void dartsLineHoldsBothProcessorsArchivesOfOneVersion() {
        List<Finding> all = resolve(INDEX, Answers.tool("dart.version", "^3.4.0", AT, "asked"));

        assertThat(line(all, "run.2-dart"))
                .as("each with the digest beside it")
                .containsPattern(
                        "x86_64\\) url='[^']*/3\\.14\\.5/sdk/dartsdk-linux-x64-release\\.zip'; sum='b{64}'")
                .containsPattern(
                        "aarch64\\) url='[^']*/3\\.14\\.5/sdk/dartsdk-linux-arm64-release\\.zip'; sum='c{64}'");
    }

    /**
     * Harm prevented: a vendor's silence reads as an archive that does not exist, or the reverse.
     */
    @ParameterizedTest
    @CsvSource({"404, false", "503, true", "0, true"})
    void onlyAnAnswerThatThereIsNoFileMeansDartHasNoneForArm64(int status, boolean unknown) {
        List<Finding> all =
                new SdkResolver(
                                (route, uri) -> {
                                    String address = uri.toString();
                                    if (address.contains("-arm64-") && status == 0) {
                                        throw new IOException("offline");
                                    }
                                    if (address.contains("-arm64-")) {
                                        throw VendorRefused.of(
                                                "storage.googleapis.com",
                                                status,
                                                HttpHeaders.of(Map.of(), (name, value) -> true),
                                                new byte[0],
                                                Instant.EPOCH,
                                                text -> false);
                                    }
                                    return address.endsWith(".sha256sum")
                                            ? "b".repeat(64) + " *dartsdk-linux-x64-release.zip"
                                            : DARTS;
                                })
                        .resolve(
                                List.of(Answers.tool("dart.version", "^3.4.0", AT, "asked")),
                                List.of())
                        .findings();

        assertThat(all.getFirst().unknown())
                .as("status %s, 0 for no answer", status)
                .isEqualTo(unknown);
        assertThat(line(all, "run.2-dart").contains("Dart 3.14.5 has no Linux archive for arm64"))
                .as("x86-64's line stands and says why arm64 has none")
                .isEqualTo(!unknown);
    }

    /** Harm prevented: a person on arm64 confirms a file whose image never builds there. */
    @Test
    void flutterIsSaidToBeMissingOnArm64AndItsLineFetchesNothingThere()
            throws IOException, InterruptedException {
        List<Finding> all = resolve(INDEX, Answers.tool("flutter.version", "any", AT, "asked"));

        assertThat(all.getFirst().note())
                .as("read before confirming")
                .contains("Flutter publishes no Linux archive for arm64");
        // Every command is a stand-in and the path holds none, so the line touches nothing.
        Process shell =
                new ProcessBuilder(
                                "/bin/sh",
                                "-c",
                                "PATH=/none; uname() { echo aarch64; }; mkdir() { :; };"
                                        + " curl() { echo fetched; }; "
                                        + line(all, "run.2-flutter").replaceFirst("^RUN ", ""))
                        .redirectErrorStream(true)
                        .start();
        shell.getOutputStream().close();
        assertThat(new String(shell.getInputStream().readAllBytes(), StandardCharsets.UTF_8))
                .as("the reason, and nothing fetched")
                .isEqualTo("Flutter publishes no Linux archive for arm64\n");
        assertThat(shell.waitFor()).as("the build ends").isNotZero();
    }

    @Test
    void nothingAllowedIsUnknownAndNotTheNewest() {
        List<Finding> all = resolve(INDEX, Answers.tool("flutter.version", "3.99.0", AT, "asked"));

        assertThat(all).as("nothing is installed").hasSize(1);
        assertThat(all.getFirst().unknown()).as("nor guessed").isTrue();
        assertThat(all.getFirst().note()).as("what was asked").contains("Flutter 3.99.0 was asked");
    }

    @Test
    void anSdkThatIsUnknownInstallsNothing() {
        List<Finding> asked =
                List.of(
                        Answers.tool("flutter.version", "any", AT, "asked"),
                        Answers.unknown(Finding.Part.TOOLS, "dart.version", AT, "contradicts"));

        assertThat(resolve(INDEX, asked.toArray(Finding[]::new)))
                .as("no Flutter whose Dart a package refuses")
                .isEqualTo(asked);
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "{}", "no JSON", "{\"releases\": [{}]}", "{\"releases\": {}}"})
    void anAnswerOfAnotherShapeInstallsNothing(String index) {
        List<Finding> all = resolve(index, Answers.tool("flutter.version", "any", AT, "asked"));

        assertThat(all).as("nothing is installed").hasSize(1);
        assertThat(all.getFirst().unknown()).as("said as unknown").isTrue();
    }
}
