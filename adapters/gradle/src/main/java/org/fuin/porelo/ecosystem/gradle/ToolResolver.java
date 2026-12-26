package org.fuin.porelo.ecosystem.gradle;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.HostUrl;
import org.fuin.porelo.ecosystem.shared.JdkDownloads;
import org.fuin.porelo.ecosystem.shared.JdkLines;
import org.fuin.porelo.ecosystem.shared.JsonNode;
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

    /** Answers what replaces {@code findings}. */
    List<Finding> resolve(List<Finding> findings) {
        List<Finding> all = new ArrayList<>(findings);
        for (Finding each : findings) {
            if (each.key().equals(JavaNeeds.MAIN) || each.key().startsWith(JavaNeeds.TOOLCHAIN)) {
                resolveJdk(all, each);
            } else if (each.key().equals(GRADLE)) {
                resolveGradle(all, each);
            }
        }
        return List.copyOf(all);
    }

    private void resolveJdk(List<Finding> all, Finding asked) {
        String major = asked.value();
        String packageKey = "package." + JavaNeeds.packageOf(Integer.parseInt(major));
        try {
            ToolArchives jdk = jdks.temurin(Integer.parseInt(major));
            String folder = JdkLines.newest("Temurin", Integer.parseInt(major));
            String note = jdk.said("Temurin %s, " + asked.note());
            all.removeIf(f -> f.key().equals(packageKey));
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
            if (jdk.uneven()) {
                // The prompt shows a tool's note but no image line's.
                all.replaceAll(
                        f -> f.equals(asked) ? Answers.line(f, f.key(), f.value(), note) : f);
            }
        } catch (ToolUnavailable e) {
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

    private void resolveGradle(List<Finding> all, Finding asked) {
        try {
            if (wrapper.isEmpty()) {
                addCurrent(all, asked);
            } else if (wrapper.get().standardFolder() && wrapper.get().folder().isPresent()) {
                addDistribution(all, asked, wrapper.get());
            }
        } catch (ToolUnavailable e) {
            all.replaceAll(f -> f.equals(asked) ? Answers.notFound(f, "Gradle", e, false) : f);
        }
    }

    // Where the wrapper itself looks, marked as it marks what it unpacked, so it fetches nothing.
    private void addDistribution(List<Finding> all, Finding asked, Wrapper from) {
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
        addUnzip(all, asked);
        all.add(Answers.line(asked, GRADLE_LINE, line, note));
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

    private void addCurrent(List<Finding> all, Finding asked) {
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
        addUnzip(all, asked);
        all.add(Answers.line(asked, GRADLE_LINE, ToolLines.install("gradle", gradle), note));
    }

    private static void addUnzip(List<Finding> all, Finding asked) {
        all.add(Answers.line(asked, "package.unzip", "unzip", "unpacks Gradle"));
    }
}
