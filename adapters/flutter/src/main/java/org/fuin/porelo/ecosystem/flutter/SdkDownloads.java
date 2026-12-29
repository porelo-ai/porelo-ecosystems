package org.fuin.porelo.ecosystem.flutter;

import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.shared.JsonNode;
import org.fuin.porelo.ecosystem.shared.ToolArchives;
import org.fuin.porelo.ecosystem.shared.ToolDownload;
import org.fuin.porelo.ecosystem.shared.ToolUnavailable;
import org.fuin.porelo.ecosystem.shared.VendorFetch;
import org.fuin.porelo.ecosystem.shared.VendorJson;
import org.fuin.porelo.forge.http.Route;

/** Finds the newest stable SDK a range allows, from its vendor's own index. */
final class SdkDownloads {
    private static final String HOST = "storage.googleapis.com";
    private static final Set<String> HOSTS = Set.of(HOST);
    private static final String FLUTTER = "https://" + HOST + "/flutter_infra_release/releases/";
    private static final String DART = "https://" + HOST + "/dart-archive/channels/stable/release/";
    private static final String DART_ARCHIVE = "/sdk/dartsdk-linux-%s-release.zip";
    private static final ToolArchives.Missing NO_FLUTTER_FOR_ARM64 =
            new ToolArchives.Missing("Flutter publishes no Linux archive for arm64");
    private static final URI FLUTTER_RELEASES = URI.create(FLUTTER + "releases_linux.json");
    private static final URI DART_RELEASES =
            URI.create(
                    "https://"
                            + HOST
                            + "/storage/v1/b/dart-archive/o"
                            + "?prefix=channels/stable/release/&delimiter=/");
    private static final Route FLUTTER_INDEX =
            new Route(
                    "flutter-releases",
                    "GET",
                    "/flutter_infra_release/releases/releases_linux.json");
    private static final Route DART_INDEX =
            new Route("dart-releases", "GET", "/storage/v1/b/{bucket}/o");
    private static final Route DART_DIGEST =
            new Route(
                    "dart-digest",
                    "GET",
                    "/dart-archive/channels/stable/release/{version}/sdk/{file}");

    /**
     * A Flutter SDK.
     *
     * @param archives its archives
     * @param dart the version of the Dart SDK inside, empty when the vendor does not say
     */
    record WithDart(ToolArchives archives, String dart) {}

    /** A release with the version it is chosen by. */
    private record Release(SdkVersion version, JsonNode content) {}

    private final VendorFetch fetch;

    SdkDownloads(VendorFetch fetch) {
        this.fetch = fetch;
    }

    /**
     * The newest stable Flutter that a range allows and whose Dart SDK another allows.
     *
     * @throws ToolUnavailable when there is none, or the vendor does not say
     */
    WithDart flutter(SdkRange flutter, SdkRange dart) {
        Release newest =
                items(VendorJson.parse(fetch, FLUTTER_INDEX, FLUTTER_RELEASES), "releases")
                        .filter(SdkDownloads::isStableForX64)
                        .filter(release -> holdsDart(release, dart))
                        .flatMap(
                                release ->
                                        SdkVersion.of(VendorJson.text(release, "version"))
                                                .map(version -> new Release(version, release))
                                                .stream())
                        .filter(release -> flutter.allows(release.version()))
                        .max(Comparator.comparing(Release::version))
                        .orElseThrow(
                                () -> new ToolUnavailable("no stable Flutter release meets it"));
        ToolArchives archives =
                new ToolArchives(
                        new ToolArchives.Found(
                                new ToolDownload(
                                        newest.version().toString(),
                                        FLUTTER + VendorJson.text(newest.content(), "archive"),
                                        VendorJson.text(newest.content(), "sha256"),
                                        HOSTS)),
                        NO_FLUTTER_FOR_ARM64);
        return new WithDart(
                archives, dartOf(newest.content()).map(SdkVersion::toString).orElse(""));
    }

    /**
     * The newest stable Dart SDK a range allows.
     *
     * @throws ToolUnavailable when there is none, or the vendor does not say
     */
    ToolArchives dart(SdkRange range) {
        JsonNode index = VendorJson.parse(fetch, DART_INDEX, DART_RELEASES);
        if (index.at("nextPageToken").isPresent()) {
            // Its order is not the versions', so the newest may stand on a page not asked for.
            throw new ToolUnavailable(HOST + " answered only a part of Dart's releases");
        }
        SdkVersion newest =
                items(index, "prefixes")
                        .flatMap(prefix -> version(VendorJson.text(prefix)).stream())
                        .filter(range::allows)
                        .max(Comparator.naturalOrder())
                        .orElseThrow(() -> new ToolUnavailable("no stable Dart release meets it"));
        String x64 = DART + newest + DART_ARCHIVE.formatted("x64");
        String arm64 = DART + newest + DART_ARCHIVE.formatted("arm64");
        return new ToolArchives(
                dart(newest, x64, fetch.answer(DART_DIGEST, digestOf(x64))),
                fetch.answerIfThere(DART_DIGEST, digestOf(arm64))
                        .map(digests -> dart(newest, arm64, digests))
                        .orElseGet(
                                () ->
                                        new ToolArchives.Missing(
                                                "Dart "
                                                        + newest
                                                        + " has no Linux archive for arm64")));
    }

    private static URI digestOf(String archive) {
        return URI.create(archive + ".sha256sum");
    }

    private static ToolArchives.Archive dart(SdkVersion version, String url, String digests) {
        return new ToolArchives.Found(
                new ToolDownload(
                        version.toString(), url, digests.strip().split("\\s+", 2)[0], HOSTS));
    }

    // Each release has a folder named by its version; the oldest ones are named by a revision.
    private static Optional<SdkVersion> version(String folder) {
        String[] parts = folder.split("/");
        return parts.length == 0 ? Optional.empty() : SdkVersion.of(parts[parts.length - 1]);
    }

    private static Stream<JsonNode> items(JsonNode index, String name) {
        List<JsonNode> items =
                index.at(name)
                        .filter(JsonNode::isArray)
                        .orElseThrow(
                                () ->
                                        new ToolUnavailable(
                                                HOST + " answered without \"" + name + "\""))
                        .items();
        return items.stream();
    }

    // An old release names no architecture, and is x64.
    private static boolean isStableForX64(JsonNode release) {
        return VendorJson.text(release, "channel").equals("stable")
                && release.at("dart_sdk_arch")
                        .flatMap(JsonNode::text)
                        .map("x64"::equals)
                        .orElse(true);
    }

    // A release that does not name its Dart SDK, or names a pre-release, is not known to fit.
    private static boolean holdsDart(JsonNode release, SdkRange dart) {
        return dart.equals(SdkRange.ANY) || dartOf(release).filter(dart::allows).isPresent();
    }

    private static Optional<SdkVersion> dartOf(JsonNode release) {
        return release.at("dart_sdk_version").flatMap(JsonNode::text).flatMap(SdkVersion::of);
    }
}
