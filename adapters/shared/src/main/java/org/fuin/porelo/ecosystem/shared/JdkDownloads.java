package org.fuin.porelo.ecosystem.shared;

import static org.fuin.porelo.ecosystem.shared.VendorJson.address;
import static org.fuin.porelo.ecosystem.shared.VendorJson.asset;
import static org.fuin.porelo.ecosystem.shared.VendorJson.githubDigest;
import static org.fuin.porelo.ecosystem.shared.VendorJson.text;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.forge.http.Route;

/** Finds the newest stable JDK of a major, from each JDK's own vendor. */
public final class JdkDownloads {
    // 25i6-25.0.5.1 since GraalVM split its own releases, 25.0.2 before: read in both forms.
    static final Pattern GRAALVM_ASSET =
            Pattern.compile(
                    "graalvm-community-jdk-(?:\\d{1,4}i(?<release>\\d{1,4})-)?"
                            + "(?<version>(?<base>\\d{1,4})(?:\\.[0-9.]*)?)_linux-(?<processor>x64|aarch64)_bin\\.tar\\.gz");

    // 1000 assets a release, as GitHub allows, under 2 KiB each: five stay under the 16 MiB bound.
    static final int RELEASES_PER_PAGE = 5;

    /** Where both vendors keep their archives. */
    static final Set<String> HOSTS = Set.of("github.com");

    private static final Route LATEST =
            new Route("adoptium", "GET", "/v3/assets/latest/{feature_version}/{jvm_impl}");
    private static final Route RELEASES =
            new Route("github", "GET", "/repos/{owner}/{repo}/releases");

    private final VendorFetch fetch;

    /**
     * The major of a GraalVM archive's name that {@link #GRAALVM_ASSET} matched.
     *
     * @param name the match
     * @return its JDK's major version, the first part of the JDK's own version
     */
    static int graalvmMajor(Matcher name) {
        return Integer.parseInt(name.group("base"));
    }

    /**
     * Asks the vendors through one fetch.
     *
     * @param fetch how an address is read
     */
    public JdkDownloads(VendorFetch fetch) {
        this.fetch = fetch;
    }

    /**
     * The newest Temurin of a major for each processor. Temurin publishes one release at different
     * times for each, so the two may differ for some days.
     *
     * @param major the JDK's major version
     * @return its archives; a processor whose newest is open to Java4Shell has none
     * @throws ToolUnavailable when neither processor has one
     */
    public ToolArchives temurin(int major) {
        // Without a processor named, one answer holds the newest of each.
        URI uri =
                URI.create(
                        "https://api.adoptium.net/v3/assets/latest/"
                                + major
                                + "/hotspot?image_type=jdk&os=linux"
                                + "&vendor=eclipse");
        List<JsonNode> rows = VendorJson.parse(fetch, LATEST, uri).items();
        List<ToolUnavailable> refused = new ArrayList<>();
        ToolArchives.Archive x64 = temurin(rows, major, Processor.X86_64, refused);
        ToolArchives.Archive arm64 = temurin(rows, major, Processor.ARM64, refused);
        if (x64 instanceof ToolArchives.Missing && arm64 instanceof ToolArchives.Missing) {
            throw refused.isEmpty()
                    ? new ToolUnavailable("Temurin names no JDK " + major)
                    : refused.getFirst();
        }
        return new ToolArchives(x64, arm64);
    }

    private static ToolArchives.Archive temurin(
            List<JsonNode> rows, int major, Processor processor, List<ToolUnavailable> refused) {
        Optional<JsonNode> its =
                rows.stream()
                        .filter(one -> text(one, "binary", "architecture").equals(processor.jdk()))
                        .findFirst();
        if (its.isEmpty()) {
            return new ToolArchives.Missing(
                    "Temurin names no JDK " + major + " for " + processor.shown());
        }
        JsonNode row = its.get();
        // Its semver folds a fourth version part into the build number, which openjdk_version
        // keeps.
        String version = text(row, "version", "openjdk_version");
        try {
            Java4Shell.refuseOpen("Temurin", major, null, version);
        } catch (ToolUnavailable e) {
            refused.add(e);
            return new ToolArchives.Missing(String.valueOf(e.getMessage()));
        }
        return new ToolArchives.Found(
                new ToolDownload(
                        version,
                        text(row, "binary", "package", "link"),
                        text(row, "binary", "package", "checksum"),
                        HOSTS));
    }

    /**
     * The newest stable GraalVM CE of a major that has an archive for x86-64, for each processor
     * from that one release.
     *
     * @param major the JDK's major version
     * @return its archives
     * @throws ToolUnavailable when none is listed, the list is refused, or the newest is open to
     *     Java4Shell
     */
    public ToolArchives graalvm(int major) {
        for (int page = 1; ; page++) {
            List<JsonNode> releases = graalvmReleases(page);
            Optional<ToolArchives> found = findGraalvm(major, releases);
            if (found.isPresent()) {
                return found.get();
            }
            if (releases.size() < RELEASES_PER_PAGE) {
                throw new ToolUnavailable("GraalVM names no release for JDK " + major);
            }
        }
    }

    private List<JsonNode> graalvmReleases(int page) {
        URI uri =
                URI.create(
                        "https://api.github.com/repos/graalvm/graalvm-ce-builds/releases"
                                + "?per_page="
                                + RELEASES_PER_PAGE
                                + "&page="
                                + page);
        JsonNode releases = VendorJson.parse(fetch, RELEASES, uri);
        if (!releases.isArray()) {
            throw new ToolUnavailable("GitHub answered no list of GraalVM's releases");
        }
        return releases.items();
    }

    private Optional<ToolArchives> findGraalvm(int major, List<JsonNode> releases) {
        for (JsonNode release : releases) {
            if (release.at("prerelease").filter(JsonNode::isTrue).isPresent()
                    || release.at("draft").filter(JsonNode::isTrue).isPresent()) {
                continue;
            }
            for (JsonNode asset : release.at("assets").map(JsonNode::items).orElse(List.of())) {
                Matcher name = GRAALVM_ASSET.matcher(text(asset, "name"));
                if (name.matches()
                        && name.group("processor").equals(Processor.X86_64.jdk())
                        && graalvmMajor(name) == major) {
                    // The releases come newest first, so an older one is no way out.
                    Java4Shell.refuseOpen(
                            "GraalVM CE", major, name.group("release"), name.group("version"));
                    return Optional.of(graalvm(name.group("version"), asset, release));
                }
            }
        }
        return Optional.empty();
    }

    private ToolArchives graalvm(String version, JsonNode x64, JsonNode release) {
        String arm64 =
                text(x64, "name")
                        .replace(
                                "_linux-" + Processor.X86_64.jdk() + "_",
                                "_linux-" + Processor.ARM64.jdk() + "_");
        return new ToolArchives(
                graalvmArchive(version, x64, release)
                        .orElseThrow(
                                () -> new ToolUnavailable("GraalVM's release names no digest")),
                asset(release, arm64)
                        .flatMap(its -> graalvmArchive(version, its, release))
                        .orElseGet(
                                () ->
                                        new ToolArchives.Missing(
                                                "GraalVM CE "
                                                        + version
                                                        + " has no archive with a digest for "
                                                        + Processor.ARM64.shown())));
    }

    private Optional<ToolArchives.Archive> graalvmArchive(
            String version, JsonNode asset, JsonNode release) {
        return graalvmDigest(asset, release)
                .map(
                        digest ->
                                new ToolArchives.Found(
                                        new ToolDownload(
                                                version,
                                                text(asset, "browser_download_url"),
                                                digest,
                                                HOSTS)));
    }

    // A release before GitHub named digests holds it in a file of its own beside the archive.
    private Optional<String> graalvmDigest(JsonNode archive, JsonNode release) {
        Optional<String> named = githubDigest(archive);
        if (named.isPresent()) {
            return named;
        }
        Optional<JsonNode> beside = asset(release, text(archive, "name") + ".sha256");
        if (beside.isPresent()) {
            String url = text(beside.get(), "browser_download_url");
            if (url.startsWith("https://github.com/")) {
                return Optional.of(
                        fetch.answer(VendorJson.GITHUB_DOWNLOAD, address(url))
                                .strip()
                                .split("\\s+")[0]);
            }
        }
        return Optional.empty();
    }
}
