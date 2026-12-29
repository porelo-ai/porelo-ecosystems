package org.fuin.porelo.ecosystem.gradle;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.HostUrl;
import org.fuin.porelo.ecosystem.shared.OwnFile;
import org.fuin.porelo.ecosystem.shared.Place;

/** The hosts a build reaches beside its repositories: documentation, plugins and toolchains. */
final class OtherHosts {
    // Where foojay sends a request for a vendor's JDK that is no release on GitHub.
    private static final Map<String, String> VENDORS =
            Map.of(
                    "JvmVendorSpec.AZUL", "cdn.azul.com",
                    "JvmVendorSpec.AMAZON", "corretto.aws",
                    "JvmVendorSpec.ORACLE", "download.oracle.com");
    private static final Pattern FOOJAY =
            Pattern.compile("[\"']org\\.gradle\\.toolchains\\.foojay-resolver");
    private static final Pattern APPLIED_FROM = Pattern.compile("\\bfrom\\s*+[:=(]\\s*+(?=[\"'])");
    private static final Pattern FROM_THE_PORTAL =
            Pattern.compile(
                    "`kotlin-dsl`|\\balias\\s*+\\(|\\b(?:id|kotlin)\\b[^\\n]{1,300}?\\bversion\\b");
    private static final Pattern DOCUMENTATION = Pattern.compile("\\b(?:links|packageListUrl)\\b");
    private static final Pattern WEB =
            Pattern.compile("[\"'](https?://[^\"'\\s$]{1,300})(?:[^\"'\\n]{0,300})[\"']");

    private static final Pattern DOWNLOAD = Pattern.compile("\\b(?:curl|wget)\\b");
    // Up to the end of the host, so a variable behind it does not matter and one in it does.
    private static final Pattern SERVER =
            Pattern.compile("https?://[A-Za-z0-9.-]{1,253}(?::\\d{1,5})?(?=[/?#\"'\\s]|$)");

    // All that is linked to is one name, plain or dotted; a call mostly means a folder.
    private static final Pattern NAMED =
            Pattern.compile(
                    "^(?:\\s*+\\.\\s*+(?:addAll|set))?+\\s*+(?:\\(|\\+?=)?+\\s*+\\*?+\\s*+"
                            + "(?:[A-Za-z_]\\w*+\\s*+\\.\\s*+)*+([A-Za-z_]\\w*+)"
                            + "(?:\\s++as\\b[^)]*+)?+[\\s)]*+$");
    private static final Pattern SET =
            Pattern.compile(
                    "\\b([A-Za-z_]\\w{0,99})\\s*+(?::[^=\\n]{1,100})?=(?!=)"
                            + "|\\bextra\\s*+\\[\\s*+[\"'](\\w{1,100})[\"']\\s*+\\]\\s*+=(?!=)");

    // The names documentation is linked to by, each with the place of its first use.
    private final Map<String, Place> named = new LinkedHashMap<>();
    private final FilePlaces places;
    private final GradleProperties properties;
    private final Hosts hosts;
    private final List<Unplaced> unplaced = new ArrayList<>();

    /**
     * Reads into the hosts of a build.
     *
     * @param places how a place is written
     * @param properties what a name in an address stands for
     * @param hosts takes the hosts
     */
    OtherHosts(FilePlaces places, GradleProperties properties, Hosts hosts) {
        this.places = places;
        this.properties = properties;
        this.hosts = hosts;
    }

    /** What nothing brings, and what no address was read for. */
    List<Unplaced> unplaced() {
        return List.copyOf(unplaced);
    }

    /** The scripts applied from an address, and the documentation linked to. */
    void read(Script script) {
        for (Matcher one : script.find(APPLIED_FROM)) {
            if (Address.read(script, one.end(), properties) instanceof Address.Read.Known known) {
                hosts.add(
                        known.address().host(),
                        at(script, one.start()),
                        "a script applied from it");
            }
        }
        readDocumentation(script);
    }

    // Javadoc and Dokka fetch the list of packages of each documentation they link to.
    private void readDocumentation(Script script) {
        String text = script.text();
        String lower = text.toLowerCase(Locale.ROOT);
        if (!lower.contains("javadoc") && !lower.contains("dokka")) {
            return;
        }
        int read = 0;
        for (Matcher one : script.find(DOCUMENTATION)) {
            if (one.start() < read) {
                continue;
            }
            read = script.statementEnd(one.end());
            Matcher name = NAMED.matcher(text.substring(one.end(), read));
            if (!addLinks(script, one.end(), read) && name.find()) {
                named.putIfAbsent(name.group(1), at(script, one.start()));
            }
        }
    }

    /** The documentation linked to by a name, once every script was read for its links. */
    void readNamedDocumentation(List<Script> scripts) {
        if (named.isEmpty()) {
            return;
        }
        Set<String> known = new HashSet<>();
        for (Script script : scripts) {
            int read = 0;
            for (Matcher one : script.find(SET)) {
                String name = one.group(1) == null ? one.group(2) : one.group(1);
                if (one.start() >= read && named.containsKey(name)) {
                    read = script.statementEnd(one.end());
                    if (addLinks(script, one.end(), read)) {
                        known.add(name);
                    }
                }
            }
        }
        named.forEach(
                (name, at) -> {
                    if (!known.contains(name)) {
                        unplaced.add(
                                new Unplaced(
                                        at.file(),
                                        at.line(),
                                        "documentation linked to by "
                                                + name
                                                + ", whose addresses went unread"
                                                + OwnFile.HOST_OR_TOOL,
                                        false));
                    }
                });
    }

    private boolean addLinks(Script script, int from, int to) {
        Matcher web = WEB.matcher(script.text().substring(from, to));
        boolean any = false;
        while (web.find()) {
            Optional<HostUrl> url = HostUrl.parse(web.group(1));
            if (url.isPresent()) {
                any = true;
                hosts.add(
                        url.get().host(),
                        at(script, from + web.start()),
                        "the documentation links to it, and its list of packages is fetched");
            }
        }
        return any;
    }

    /** Where a build's {@code gradlew} fetches the wrapper's jar from, when it is not there. */
    void readWrapperJars(List<Path> builds) {
        for (Path build : builds) {
            Path gradlew = build.resolve("gradlew");
            if (Files.isRegularFile(gradlew)
                    && !Files.exists(build.resolve("gradle/wrapper/gradle-wrapper.jar"))
                    && !readDownloads(gradlew)) {
                unplaced.add(
                        new Unplaced(
                                places.of(gradlew, 0).file(),
                                0,
                                "the wrapper's jar is not in the checkout, and where gradlew takes"
                                        + " it from went unread"
                                        + OwnFile.HOST_OR_TOOL,
                                false));
            }
        }
    }

    private boolean readDownloads(Path gradlew) {
        List<String> lines =
                BoundedFile.text(gradlew, BoundedFile.BY_HAND).orElse("").lines().toList();
        boolean any = false;
        boolean goesOn = false;
        boolean download = false;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (!goesOn) {
                download = false;
                if (line.stripLeading().startsWith("#")) {
                    continue;
                }
            }
            download |= DOWNLOAD.matcher(line).find();
            goesOn = line.endsWith("\\");
            Matcher server = SERVER.matcher(line);
            while (download && server.find()) {
                Optional<HostUrl> url = HostUrl.parse(server.group());
                if (url.isPresent()) {
                    any = true;
                    hosts.add(
                            url.get().host(),
                            places.of(gradlew, i + 1),
                            "gradlew downloads the wrapper's jar from it");
                }
            }
        }
        return any;
    }

    /** The plugin portal, which Gradle asks when a build's settings name no plugin repository. */
    void readDefaultPortal(BuildFiles files) {
        for (var build : files.builds()) {
            Optional<Script> settings = files.settings(build);
            if (settings.filter(RepositoryBlocks::namesPluginRepositories).isPresent()) {
                continue;
            }
            files.scripts().stream()
                    .filter(script -> script.build().equals(build))
                    .flatMap(
                            script ->
                                    script.find(FROM_THE_PORTAL).stream()
                                            .filter(
                                                    one ->
                                                            script.blocksAt(one.start())
                                                                    .contains("plugins"))
                                            .map(one -> at(script, one.start())))
                    .findFirst()
                    .ifPresent(
                            place ->
                                    hosts.add(
                                            "plugins.gradle.org",
                                            place,
                                            "a plugin from Gradle's plugin portal, its default"));
        }
    }

    /** Where Gradle downloads the toolchains no installed JDK can stand for. */
    void readToolchains(BuildFiles files, List<JavaNeeds.Computed> computed) {
        // Whether the settings apply a convention plugin of the build's own is not followed.
        boolean resolver =
                Stream.concat(
                                files.builds().stream()
                                        .flatMap(build -> files.settings(build).stream()),
                                files.scripts().stream().filter(OtherHosts::isSettingsPlugin))
                        .anyMatch(settings -> FOOJAY.matcher(settings.text()).find());
        for (JavaNeeds.Computed one : computed) {
            Place at = one.place();
            if (!resolver) {
                unplaced.add(
                        new Unplaced(
                                at.file(),
                                at.line(),
                                "a toolchain only the build's code names in full, and no plugin that"
                                        + " downloads it; it must stand in the image"
                                        + OwnFile.HOST_OR_TOOL,
                                true));
                continue;
            }
            unplaced.add(
                    new Unplaced(
                            at.file(),
                            at.line(),
                            "a toolchain the build's code names, which Gradle downloads in the task"
                                    + " by foojay's resolver: nobody checked that JDK, and it can be"
                                    + " one open to Java4Shell (CVE-2026-114938)",
                            false));
            hosts.add(
                    "api.foojay.io",
                    at,
                    "a toolchain the build's code names, which Gradle downloads");
            String host = VENDORS.get(one.vendor());
            if (host != null) {
                hosts.add(host, at, "that toolchain's vendor");
            }
        }
    }

    private static boolean isSettingsPlugin(Script script) {
        String name = script.file().getFileName().toString();
        return name.endsWith(".settings.gradle") || name.endsWith(".settings.gradle.kts");
    }

    /** What Gradle downloads its daemon's JDK from, where the checkout pins another vendor's. */
    void readDaemon(JavaNeeds.Daemon daemon) {
        Place at = daemon.place();
        List<String> from =
                daemon.urls().stream()
                        .flatMap(url -> HostUrl.parse(url).stream())
                        .map(HostUrl::host)
                        .distinct()
                        .toList();
        String what = "Gradle's daemon asks for a JDK of " + daemon.vendor() + ", ";
        if (from.isEmpty()) {
            unplaced.add(
                    new Unplaced(
                            at.file(),
                            at.line(),
                            what
                                    + "and no toolchainUrl says where from; it must stand in the"
                                    + " image"
                                    + OwnFile.HOST_OR_TOOL,
                            true));
            return;
        }
        unplaced.add(
                new Unplaced(
                        at.file(),
                        at.line(),
                        what
                                + "which Gradle downloads in the task from "
                                + String.join(" and ", from)
                                + ": nobody checked that JDK, and it can be one open to Java4Shell"
                                + " (CVE-2026-114938)",
                        false));
        from.forEach(host -> hosts.add(host, at, "the JDK of Gradle's daemon"));
        String vendors = VENDORS.get("JvmVendorSpec." + daemon.vendor().toUpperCase(Locale.ROOT));
        if (vendors != null) {
            hosts.add(vendors, at, "that JDK's vendor");
        }
    }

    private Place at(Script script, int offset) {
        return places.of(script.file(), script.line(offset));
    }
}
