package org.fuin.porelo.ecosystem.npm;

import java.net.URI;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.fuin.porelo.ecosystem.shared.JsonNode;
import org.fuin.porelo.ecosystem.shared.ToolDownload;
import org.fuin.porelo.ecosystem.shared.ToolUnavailable;
import org.fuin.porelo.ecosystem.shared.VendorFetch;
import org.fuin.porelo.ecosystem.shared.VendorJson;
import org.fuin.porelo.forge.http.Route;
import org.jspecify.annotations.Nullable;

/** Finds a package manager's archive in the registry, with the digest the registry names. */
final class ManagerDownloads {
    private static final String HOST = "registry.npmjs.org";
    private static final String REGISTRY = "https://" + HOST + "/";
    private static final Route TAGS = new Route("npm", "GET", "/-/package/{package}/dist-tags");
    private static final Route PACKAGE = new Route("npm", "GET", "/{package}");
    private static final Route VERSION = new Route("npm", "GET", "/{package}/{version}");
    // Where every Yarn from 2 on is published; the package "yarn" ends before it.
    private static final String MODERN_YARN = "@yarnpkg/cli-dist";
    private static final String SHA512 = "sha512-";
    // Each is a request, and the whole call has one time limit.
    private static final int MOST_TRIED = 5;

    private final VendorFetch fetch;

    ManagerDownloads(VendorFetch fetch) {
        this.fetch = fetch;
    }

    /**
     * A package manager found.
     *
     * @param download its archive
     * @param failure why it may not run on the Node there, or nothing
     */
    record Found(ToolDownload download, String failure) {}

    /**
     * A package manager's archive.
     *
     * @param name its name, one of {@link ManagerNeed#PACKAGES}
     * @param asked an exact version, a range, or nothing for the newest
     * @param node the Node that is to run it
     * @throws ToolUnavailable when there is none, or the registry gives no usable answer
     */
    Found manager(String name, String asked, String node) {
        String path = path(name, asked);
        if (VersionRange.isExact(asked)) {
            JsonNode row = row(path, asked);
            return new Found(
                    download(asked, row),
                    runsOn(row, node)
                            ? ""
                            : "it needs Node " + nodes(row) + ", and " + node + " is there");
        }
        Releases releases = new Releases(path, VersionRange.of(asked));
        int tried = 0;
        // The newest of each major, as one that needs a newer Node mostly does so in all of them.
        for (long major = releases.newestMajor(); major >= 0 && tried < MOST_TRIED; major--) {
            Optional<String> version = releases.newestOf(major);
            if (version.isPresent()) {
                tried++;
                JsonNode row = row(path, version.get());
                if (runsOn(row, node)) {
                    return new Found(download(version.get(), row), "");
                }
            }
        }
        throw new ToolUnavailable(
                tried == 0
                        ? "the registry names no stable release of it"
                        : "no newest release of it runs on Node " + node);
    }

    private static String path(String name, String asked) {
        String known = Optional.ofNullable(ManagerNeed.PACKAGES.get(name)).orElseThrow();
        boolean modern =
                name.equals(ManagerNeed.YARN)
                        && !VersionRange.of(asked).endsBelow(ManagerNeed.MODERN_YARN);
        return (modern ? MODERN_YARN : known).replace("@", "%40").replace("/", "%2F");
    }

    /** What of a package is published and fits a range, none above its latest. */
    private final class Releases {
        private final String path;
        private final VersionRange range;
        private final JsonNode tags;
        private final String latest;
        private @Nullable List<String> all;

        Releases(String path, VersionRange range) {
            this.path = path;
            this.range = range;
            this.tags =
                    VendorJson.parse(
                            fetch, TAGS, URI.create(REGISTRY + "-/package/" + path + "/dist-tags"));
            this.latest = VendorJson.text(tags, "latest");
            if (!VersionRange.isStable(latest)) {
                throw new ToolUnavailable("the registry names no stable release as its latest");
            }
        }

        long newestMajor() {
            return VersionRange.major(latest);
        }

        // The tags are a short answer and name the newest of a major; the list of all releases is
        // long, so it is asked only where the range leaves that newest one out.
        Optional<String> newestOf(long major) {
            if (!range.takesAnyOf(major)) {
                return Optional.empty();
            }
            String newest =
                    major == newestMajor()
                            ? latest
                            : tags.at("latest-" + major).flatMap(JsonNode::text).orElse("");
            if (VersionRange.isStable(newest)
                    && VersionRange.major(newest) == major
                    && range.takes(newest)) {
                return Optional.of(newest);
            }
            // A release above the latest is one its makers do not give out yet.
            return all().stream()
                    .filter(VersionRange::isStable)
                    .filter(version -> VersionRange.major(version) == major)
                    .filter(range::takes)
                    .filter(v -> VersionRange.number(v) <= VersionRange.number(latest))
                    .max(Comparator.comparingLong(VersionRange::number));
        }

        private List<String> all() {
            if (all == null) {
                all =
                        VendorJson.parse(fetch, PACKAGE, URI.create(REGISTRY + path))
                                .at("versions")
                                .map(versions -> List.copyOf(versions.members().keySet()))
                                .orElse(List.of());
            }
            return all;
        }
    }

    private static boolean runsOn(JsonNode row, String node) {
        return VersionRange.meets(nodes(row), node);
    }

    private static String nodes(JsonNode row) {
        return row.at("engines", "node").flatMap(JsonNode::text).orElse("");
    }

    private JsonNode row(String path, String version) {
        return VendorJson.parse(fetch, VERSION, URI.create(REGISTRY + path + "/" + version));
    }

    private static ToolDownload download(String version, JsonNode row) {
        String integrity = VendorJson.text(row, "dist", "integrity");
        if (!integrity.startsWith(SHA512)) {
            throw new ToolUnavailable("a digest of another kind");
        }
        String digest;
        try {
            digest =
                    HexFormat.of()
                            .formatHex(
                                    Base64.getDecoder()
                                            .decode(integrity.substring(SHA512.length())));
        } catch (IllegalArgumentException e) {
            throw new ToolUnavailable("a digest that is no digest", e);
        }
        String archive = VendorJson.text(row, "dist", "tarball").replace("@", "%40");
        return new ToolDownload(version, archive, digest, Set.of(HOST));
    }
}
