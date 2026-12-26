package org.fuin.porelo.ecosystem.npm;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.shared.JsonNode;
import org.fuin.porelo.ecosystem.shared.ToolArchives;
import org.fuin.porelo.ecosystem.shared.ToolDownload;
import org.fuin.porelo.ecosystem.shared.ToolUnavailable;
import org.fuin.porelo.ecosystem.shared.VendorFetch;
import org.fuin.porelo.ecosystem.shared.VendorJson;
import org.fuin.porelo.forge.http.Route;

/** Finds a Node by its vendor's index, and its archive's digest in the sums beside it. */
final class NodeDownloads {
    private static final String HOST = "nodejs.org";
    private static final String DIST = "https://" + HOST + "/dist/";
    private static final Route INDEX = new Route("node", "GET", "/dist/index.json");
    private static final Route SUMS = new Route("node", "GET", "/dist/{version}/SHASUMS256.txt");
    private static final Pattern STABLE = Pattern.compile("v\\d{1,6}\\.\\d{1,6}\\.\\d{1,6}");
    private static final Set<String> NEWEST = Set.of("node", "stable", "latest", "current");
    private static final String LTS = "lts/";

    /** One release; {@code lts} is its line's name, or empty. */
    private record Release(String version, String lts) {}

    private final VendorFetch fetch;

    NodeDownloads(VendorFetch fetch) {
        this.fetch = fetch;
    }

    /**
     * The newest Node a checkout's wish takes: of a line with long-term support where the wish
     * leaves the line open. It has an archive for x86-64, and that version's for arm64 with it.
     *
     * @throws ToolUnavailable when there is none, or its vendor gives no usable answer
     */
    ToolArchives node(String asked) {
        List<Release> fitting = releases().stream().filter(wish(asked)).toList();
        Comparator<Release> byVersion =
                Comparator.comparingLong(r -> VersionRange.number(r.version()));
        String version =
                fitting.stream()
                        .filter(r -> !r.lts().isEmpty() && !NEWEST.contains(asked))
                        .max(byVersion)
                        .or(() -> fitting.stream().max(byVersion))
                        .map(Release::version)
                        .orElseThrow(() -> new ToolUnavailable("no release meets it"));
        String sums = fetch.answer(SUMS, URI.create(DIST + version + "/SHASUMS256.txt"));
        return new ToolArchives(
                archive(version, "x64", sums)
                        .orElseThrow(() -> new ToolUnavailable(HOST + " names no such archive")),
                archive(version, "arm64", sums)
                        .orElseGet(
                                () ->
                                        new ToolArchives.Missing(
                                                "Node "
                                                        + version.substring(1)
                                                        + " has no Linux archive for arm64")));
    }

    private static Optional<ToolArchives.Archive> archive(
            String version, String processor, String sums) {
        String file = "node-" + version + "-linux-" + processor + ".tar.xz";
        return sums.lines()
                .map(line -> line.split("\\s+"))
                .filter(line -> line.length == 2 && line[1].equals(file))
                .findFirst()
                .map(
                        line ->
                                new ToolArchives.Found(
                                        new ToolDownload(
                                                version.substring(1),
                                                DIST + version + "/" + file,
                                                line[0],
                                                Set.of(HOST))));
    }

    private static Predicate<Release> wish(String asked) {
        if (NEWEST.contains(asked)) {
            return release -> true;
        }
        if (asked.startsWith(LTS)) {
            String line = asked.substring(LTS.length());
            return release ->
                    !release.lts().isEmpty() && (line.equals("*") || release.lts().equals(line));
        }
        VersionRange range = VersionRange.of(asked);
        return release -> range.takes(release.version());
    }

    private List<Release> releases() {
        JsonNode index = VendorJson.parse(fetch, INDEX, URI.create(DIST + "index.json"));
        List<Release> all = new ArrayList<>();
        for (JsonNode row : index.items()) {
            String version = VendorJson.text(row, "version");
            boolean built =
                    row.at("files").stream()
                            .flatMap(files -> files.items().stream())
                            .anyMatch(file -> file.text().orElse("").equals("linux-x64"));
            // A pre-release never counts, whatever stands beside it.
            if (built && STABLE.matcher(version).matches()) {
                String lts = row.at("lts").flatMap(JsonNode::text).orElse("");
                all.add(new Release(version, lts.toLowerCase(Locale.ROOT)));
            }
        }
        return all;
    }
}
