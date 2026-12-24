package org.fuin.porelo.ecosystem.pip;

import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.shared.ToolDownload;
import org.fuin.porelo.ecosystem.shared.ToolUnavailable;
import org.fuin.porelo.ecosystem.shared.VendorFetch;
import org.fuin.porelo.forge.http.Route;

/** Finds the newest stable Python a project allows among the builds of python-build-standalone. */
final class PythonDownloads {
    private static final String RELEASES =
            "https://github.com/astral-sh/python-build-standalone/releases/";
    private static final Route LATEST =
            new Route("github-latest", "GET", "/{owner}/{repo}/releases/latest/download/{file}");
    // A pre-release has letters in its version and so does not match.
    private static final Pattern BUILD =
            Pattern.compile(
                    "([0-9a-f]{64}) [ *](cpython-(\\d{1,4}\\.\\d{1,4}\\.\\d{1,4})\\+(\\d{8})"
                            + "-x86_64-unknown-linux-gnu-install_only_stripped\\.tar\\.gz)");

    private final VendorFetch fetch;

    PythonDownloads(VendorFetch fetch) {
        this.fetch = fetch;
    }

    /**
     * The newest stable build a range allows. One release holds only the newest patch of each
     * series.
     *
     * @throws ToolUnavailable when none fits
     */
    ToolDownload python(VersionRange range) {
        String sums = fetch.answer(LATEST, URI.create(RELEASES + "latest/download/SHA256SUMS"));
        Optional<ToolDownload> newest = Optional.empty();
        List<Integer> newestVersion = List.of();
        Matcher build = BUILD.matcher(sums);
        while (build.find()) {
            List<Integer> version = VersionRange.numbers(build.group(3));
            if (range.allows(version) && VersionRange.compare(version, newestVersion) > 0) {
                newestVersion = version;
                newest = Optional.of(download(build));
            }
        }
        return newest.orElseThrow(
                () -> new ToolUnavailable("the standalone builds hold no such stable Python"));
    }

    private static ToolDownload download(Matcher build) {
        String file = build.group(2).replace("+", "%2B");
        return new ToolDownload(
                build.group(3),
                RELEASES + "download/" + build.group(4) + "/" + file,
                build.group(1),
                Set.of("github.com"));
    }
}
