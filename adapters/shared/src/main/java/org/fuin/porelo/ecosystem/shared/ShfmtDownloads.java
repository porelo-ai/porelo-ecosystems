package org.fuin.porelo.ecosystem.shared;

import static org.fuin.porelo.ecosystem.shared.VendorJson.address;
import static org.fuin.porelo.ecosystem.shared.VendorJson.asset;
import static org.fuin.porelo.ecosystem.shared.VendorJson.githubDigest;
import static org.fuin.porelo.ecosystem.shared.VendorJson.text;

import java.net.URI;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.fuin.porelo.forge.http.Route;

/** Finds the shfmt a build pins, from its vendor's GitHub release. */
public final class ShfmtDownloads {
    // It stands in the release's address, so nothing but a plain version is asked.
    private static final Pattern VERSION = Pattern.compile("\\d{1,4}(\\.\\d{1,4}){1,3}");
    private static final String RELEASES = "https://api.github.com/repos/mvdan/sh/releases/tags/v";
    private static final Route RELEASE =
            new Route("github", "GET", "/repos/{owner}/{repo}/releases/tags/{tag}");
    private static final String SUMS = "sha256sums.txt";

    private final VendorFetch fetch;

    /**
     * Asks the vendor through one fetch.
     *
     * @param fetch how an address is read
     */
    public ShfmtDownloads(VendorFetch fetch) {
        this.fetch = fetch;
    }

    /**
     * The Linux binaries of exactly one version, which a release has for x86-64 at least.
     *
     * @param version the version as Spotless takes it, such as {@code 3.12.0}
     * @return its binaries
     * @throws ToolUnavailable when the release, its binary or its digest is not found
     */
    public ToolArchives shfmt(String version) {
        if (!VERSION.matcher(version).matches()) {
            throw new ToolUnavailable("no plain version of shfmt: " + version);
        }
        JsonNode release = VendorJson.parse(fetch, RELEASE, URI.create(RELEASES + version));
        if (release.at("prerelease").filter(JsonNode::isTrue).isPresent()
                || release.at("draft").filter(JsonNode::isTrue).isPresent()
                || release.at("assets").filter(JsonNode::isArray).isEmpty()) {
            throw new ToolUnavailable("shfmt names no stable release " + version);
        }
        String prefix = "shfmt_v" + version + "_linux_";
        JsonNode x64 =
                asset(release, prefix + "amd64")
                        .orElseThrow(
                                () ->
                                        new ToolUnavailable(
                                                "shfmt's release "
                                                        + version
                                                        + " holds no Linux x86-64 binary"));
        return new ToolArchives(
                binary(version, x64, release)
                        .orElseThrow(
                                () ->
                                        new ToolUnavailable(
                                                "shfmt's release names no digest of "
                                                        + text(x64, "name"))),
                asset(release, prefix + "arm64")
                        .flatMap(its -> binary(version, its, release))
                        .orElseGet(
                                () ->
                                        new ToolArchives.Missing(
                                                "shfmt "
                                                        + version
                                                        + " has no Linux binary with a digest for "
                                                        + Processor.ARM64.shown())));
    }

    private Optional<ToolArchives.Archive> binary(
            String version, JsonNode binary, JsonNode release) {
        return githubDigest(binary)
                .or(() -> fromSums(release, text(binary, "name")))
                .map(
                        digest ->
                                new ToolArchives.Found(
                                        new ToolDownload(
                                                version,
                                                text(binary, "browser_download_url"),
                                                digest,
                                                Set.of("github.com"))));
    }

    // A release before GitHub named digests lists them in one file beside the binaries.
    private Optional<String> fromSums(JsonNode release, String name) {
        Optional<JsonNode> sums = asset(release, SUMS);
        if (sums.isPresent()) {
            String url = text(sums.get(), "browser_download_url");
            if (url.startsWith("https://github.com/")) {
                for (String line :
                        fetch.answer(VendorJson.GITHUB_DOWNLOAD, address(url)).lines().toList()) {
                    String[] parts = line.strip().split("\\s+");
                    if (parts.length == 2
                            && (parts[1].equals(name) || parts[1].equals("*" + name))) {
                        return Optional.of(parts[0]);
                    }
                }
            }
        }
        return Optional.empty();
    }
}
