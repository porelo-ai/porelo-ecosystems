package org.fuin.porelo.ecosystem.gradle;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Resolution;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.HostUrl;
import org.fuin.porelo.ecosystem.shared.JdkDownloads;
import org.fuin.porelo.ecosystem.shared.JdkLines;
import org.fuin.porelo.ecosystem.shared.JsonNode;
import org.fuin.porelo.ecosystem.shared.Lookup;
import org.fuin.porelo.ecosystem.shared.ToolArchives;
import org.fuin.porelo.ecosystem.shared.ToolDownload;
import org.fuin.porelo.ecosystem.shared.ToolLines;
import org.fuin.porelo.ecosystem.shared.ToolUnavailable;
import org.fuin.porelo.ecosystem.shared.VendorFetch;
import org.fuin.porelo.ecosystem.shared.VendorJson;
import org.fuin.porelo.forge.http.Route;

/**
 * Makes the tools exact: each JDK's package gives way to the newest Temurin of its major, and
 * Gradle is laid into the image. A tool whose vendor gives no usable answer stays as detected.
 */
final class ToolResolver {
    /** The version of Gradle, which the wrapper names or the vendor. */
    static final String GRADLE = "gradle.version";

    /** The key of Gradle among the tools. */
    static final String TOOL = "gradle";

    private static final String SERVICES = "services.gradle.org";
    private static final Route CURRENT = new Route("gradle", "GET", "/versions/current");
    private static final Route DIGEST = new Route("gradle", "GET", "/distributions/{file}");
    private static final String GRADLE_LINE = "run.3-gradle";

    private final VendorFetch fetch;
    private final JdkDownloads jdks;
    private final Optional<Wrapper> wrapper;
    private final boolean besideMaven;

    /**
     * Resolves for one checkout.
     *
     * @param fetch how a vendor is asked
     * @param wrapper the checkout's wrapper
     * @param besideMaven whether Maven's adapter names the JDK a build finds first
     */
    ToolResolver(VendorFetch fetch, Optional<Wrapper> wrapper, boolean besideMaven) {
        this.fetch = fetch;
        this.jdks = new JdkDownloads(fetch);
        this.wrapper = wrapper;
        this.besideMaven = besideMaven;
    }

    /** Answers what replaces {@code findings} and {@code tools}. */
    Resolution resolve(List<Finding> findings, List<Tool> tools) {
        Lookup lookup = new Lookup(tools);
        List<Finding> all = new ArrayList<>(findings);
        for (Finding each : findings) {
            if (each.key().equals(JavaNeeds.MAIN) || each.key().startsWith(JavaNeeds.TOOLCHAIN)) {
                resolveJdk(all, each, lookup);
            } else if (each.key().equals(GRADLE)) {
                resolveGradle(all, each, lookup);
            }
        }
        return lookup.answer(all);
    }

    private void resolveJdk(List<Finding> all, Finding asked, Lookup lookup) {
        String major = asked.value();
        String packageKey = "package." + JavaNeeds.packageOf(Integer.parseInt(major));
        try {
            ToolArchives jdk = jdks.temurin(Integer.parseInt(major));
            String folder = JdkLines.newest("Temurin", Integer.parseInt(major));
            String note = jdk.said("Temurin %s, " + asked.note());
            all.removeIf(f -> f.key().equals(packageKey));
            int before = all.size();
            all.add(JdkLines.unpacked(asked, folder, jdk, note));
            // Gradle looks for installed JDKs there.
            all.add(
                    Answers.line(
                            asked,
                            "run.2-gradle-jvm-" + major,
                            "RUN mkdir -p /usr/lib/jvm; ln -sfn /opt/%1$s /usr/lib/jvm/%1$s"
                                    .formatted(folder),
                            note));
            if (asked.key().equals(JavaNeeds.MAIN)) {
                all.addAll(main(asked, folder, note));
            }
            lookup.found(isJdk(major), jdk, major, all.subList(before, all.size()));
            if (jdk.uneven()) {
                // The prompt shows a tool's note but no image line's.
                all.replaceAll(
                        f -> f.equals(asked) ? Answers.line(f, f.key(), f.value(), note) : f);
            }
        } catch (ToolUnavailable e) {
            boolean stoodIn =
                    !e.openJdk() && all.stream().anyMatch(f -> f.key().equals(packageKey));
            if (!stoodIn) {
                lookup.settled(isJdk(major), "", Answers.missed("Java " + major, e), List.of());
            }
            // A distribution's package of a JDK open to Java4Shell is no less open.
            all.replaceAll(
                    f ->
                            f.key().equals(packageKey) || f.equals(asked)
                                    ? Answers.notFound(
                                            f,
                                            "Java " + major,
                                            e,
                                            e.openJdk() && f.key().equals(packageKey))
                                    : f);
        }
    }

    // One asked for by a release nothing packages has no version before it is looked up.
    private static Predicate<Tool> isJdk(String major) {
        return tool ->
                tool.key().equals(JavaNeeds.JAVA)
                        && (tool.version().equals(major)
                                || tool.asks().stream().anyMatch(a -> a.value().equals(major)));
    }

    private List<Finding> main(Finding asked, String folder, String note) {
        if (!besideMaven) {
            return JdkLines.home(asked, folder, note);
        }
        return List.of(
                JdkLines.rest(asked, folder, note),
                Answers.line(
                        asked,
                        "env.GRADLE_OPTS",
                        "-Dorg.gradle.java.home=/opt/" + folder,
                        note + "; JAVA_HOME is the Maven build's"));
    }

    private void resolveGradle(List<Finding> all, Finding asked, Lookup lookup) {
        try {
            if (wrapper.isEmpty()) {
                addCurrent(all, asked, lookup);
            } else if (wrapper.get().standardFolder() && wrapper.get().folder().isPresent()) {
                addDistribution(all, asked, wrapper.get(), lookup);
            }
        } catch (ToolUnavailable e) {
            all.replaceAll(f -> f.equals(asked) ? Answers.notFound(f, "Gradle", e, false) : f);
            if (wrapper.isEmpty()) {
                // With one, the wrapper fetches Gradle in the task.
                lookup.failed(TOOL, Answers.missed("Gradle", e));
            }
        }
    }

    // Where the wrapper itself looks, marked as it marks what it unpacked, so it fetches nothing.
    private void addDistribution(List<Finding> all, Finding asked, Wrapper from, Lookup lookup) {
        String version = from.version().orElseThrow();
        ToolDownload gradle =
                new ToolDownload(
                        version,
                        from.url(),
                        from.digest().orElseGet(() -> digest(from)).toLowerCase(Locale.ROOT),
                        hosts(from));
        String line =
                "RUN set -eu; id -u agent >/dev/null 2>&1"
                        + " || useradd --create-home --shell /bin/bash agent;"
                        + " d=~agent/.gradle/wrapper/dists/%s; mkdir -p \"$d\"; "
                                .formatted(from.folder().orElseThrow())
                        + ToolLines.fetch("/tmp/gradle.zip", gradle)
                        + " unzip -q /tmp/gradle.zip -d \"$d\"; rm /tmp/gradle.zip;"
                        + " touch \"$d/%s.ok\"; chown -R agent: ~agent/.gradle"
                                .formatted(from.archiveName().orElseThrow());
        String note = "Gradle " + version + ", laid where the checkout's wrapper looks for it";
        // The wrapper's hosts stand at its own file, and nothing else's do.
        all.removeIf(f -> f.key().startsWith("host.") && f.file().equals(Wrapper.FILE));
        lookup.found(TOOL, version, added(all, asked, line, note));
    }

    private String digest(Wrapper from) {
        if (!host(from).equals(SERVICES)) {
            throw new ToolUnavailable(
                    "the wrapper pins no distributionSha256Sum, and only Gradle's own server names"
                            + " a digest");
        }
        return fetch.answer(
                        DIGEST,
                        URI.create(
                                "https://"
                                        + SERVICES
                                        + "/distributions/"
                                        + from.archiveName().orElseThrow()
                                        + ".sha256"))
                .strip();
    }

    private static String host(Wrapper from) {
        return HostUrl.parse(from.url()).map(HostUrl::host).orElse("");
    }

    // Another host than Gradle's own is taken with the digest the checkout pins.
    private static Set<String> hosts(Wrapper from) {
        return Set.of(host(from));
    }

    private void addCurrent(List<Finding> all, Finding asked, Lookup lookup) {
        JsonNode current =
                VendorJson.parse(
                        fetch, CURRENT, URI.create("https://" + SERVICES + "/versions/current"));
        ToolDownload gradle =
                new ToolDownload(
                        VendorJson.text(current, "version"),
                        VendorJson.text(current, "downloadUrl"),
                        VendorJson.text(current, "checksum"),
                        Set.of(SERVICES));
        String note = "Gradle " + gradle.version() + ", the newest stable: " + asked.note();
        all.replaceAll(f -> f.equals(asked) ? Answers.line(f, GRADLE, gradle.version(), note) : f);
        lookup.found(
                TOOL,
                gradle.version(),
                added(all, asked, ToolLines.install("gradle", gradle), note));
    }

    private static List<Finding> added(List<Finding> all, Finding asked, String line, String note) {
        List<Finding> two =
                List.of(
                        Answers.line(asked, "package.unzip", "unzip", "unpacks Gradle"),
                        Answers.line(asked, GRADLE_LINE, line, note));
        all.addAll(two);
        return two;
    }
}
