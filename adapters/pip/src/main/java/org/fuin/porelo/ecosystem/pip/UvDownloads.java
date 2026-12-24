package org.fuin.porelo.ecosystem.pip;

import java.net.URI;
import java.util.Optional;
import java.util.Set;
import org.fuin.porelo.ecosystem.shared.JsonNode;
import org.fuin.porelo.ecosystem.shared.ToolDownload;
import org.fuin.porelo.ecosystem.shared.ToolUnavailable;
import org.fuin.porelo.ecosystem.shared.VendorFetch;
import org.fuin.porelo.ecosystem.shared.VendorJson;
import org.fuin.porelo.forge.http.Route;

/** Finds the uv a project asks for from the manifest each of its releases publishes. */
final class UvDownloads {
    private static final String RELEASES = "https://github.com/astral-sh/uv/releases/";
    private static final String ARCHIVE = "uv-x86_64-unknown-linux-gnu.tar.gz";
    private static final String MANIFEST = "dist-manifest.json";
    private static final Route LATEST =
            new Route("github-latest", "GET", "/{owner}/{repo}/releases/latest/download/{file}");
    private static final Route RELEASE =
            new Route("github-download", "GET", "/{owner}/{repo}/releases/download/{tag}/{file}");

    private final VendorFetch fetch;

    UvDownloads(VendorFetch fetch) {
        this.fetch = fetch;
    }

    /**
     * The uv a project requires: the version it pins exactly, else the newest.
     *
     * @param asked the specifiers of its {@code required-version}, empty for any
     * @throws ToolUnavailable when it is not found, or the newest is not allowed
     */
    ToolDownload uv(String asked) {
        VersionRange range;
        try {
            range = VersionRange.of(asked);
        } catch (IllegalArgumentException e) {
            throw new ToolUnavailable("its version is written in a form that is not read", e);
        }
        Optional<String> pinned = range.version();
        JsonNode manifest =
                pinned.isPresent()
                        ? VendorJson.parse(
                                fetch, RELEASE, address("download/" + pinned.get() + "/"))
                        : VendorJson.parse(fetch, LATEST, address("latest/download/"));
        String version = VendorJson.text(manifest, "announcement_tag");
        if (!version.matches("\\d{1,4}\\.\\d{1,4}\\.\\d{1,4}")) {
            throw new ToolUnavailable("the newest is no stable release");
        }
        if (!range.allows(VersionRange.numbers(version))) {
            throw new ToolUnavailable("the newest is " + version);
        }
        return new ToolDownload(
                version,
                RELEASES + "download/" + version + "/" + ARCHIVE,
                VendorJson.text(manifest, "artifacts", ARCHIVE, "checksums", "sha256"),
                Set.of("github.com"));
    }

    private static URI address(String folder) {
        return URI.create(RELEASES + folder + MANIFEST);
    }
}
