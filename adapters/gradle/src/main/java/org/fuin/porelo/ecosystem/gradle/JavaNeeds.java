package org.fuin.porelo.ecosystem.gradle;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.api.ToolAsk;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.PropertiesFile;
import org.fuin.porelo.ecosystem.shared.Tools;

/**
 * The JDKs a build asks for: one that runs Gradle, and each toolchain beside it, since Gradle takes
 * a toolchain only from an installed JDK of exactly that version, or downloads it.
 */
final class JavaNeeds {
    /**
     * The JDK that runs Gradle. A name of its own: Maven's adapter answers {@code java.version}.
     */
    static final String MAIN = "gradle.java.version";

    /** The key of a JDK among the tools, one entry for each release. */
    static final String JAVA = "java";

    /** A JDK beside it, followed by its major version. */
    static final String TOOLCHAIN = "gradle.toolchain.";

    /** Where a checkout pins the JDK of Gradle's daemon. */
    static final String DAEMON = "gradle/gradle-daemon-jvm.properties";

    /** A toolchain only Gradle can get, with its vendor as a script names it, or nothing. */
    record Computed(Place place, String vendor) {}

    /** A JDK of another vendor's for Gradle's daemon, and where its file says to get it. */
    record Daemon(Place place, String vendor, List<String> urls) {}

    private static final int HIGHEST = 99;
    private static final int LOWEST = 8;

    private static final Pattern OF =
            Pattern.compile("\\b(?:JavaLanguageVersion\\s*+\\.\\s*+of|jvmToolchain)\\s*+(\\()");
    private static final Pattern MAPPED =
            Pattern.compile("\\bJavaLanguageVersion\\s*+::\\s*+of\\b");
    private static final Pattern IN_CATALOG =
            Pattern.compile(
                    "\\blibs\\.(?:versions\\.([\\w.]+?)(?:\\.(?:get|map|asProvider)\\b|\\s|$)"
                            + "|findVersion\\(\\s*[\"']([\\w.-]+)[\"'])");
    private static final Pattern NUMBER = Pattern.compile("[\"']?(\\d{1,2})[\"']?");
    private static final Pattern COMPATIBILITY =
            Pattern.compile(
                    "\\b(?:source|target)Compatibility(?:\\s*+(?:=|\\.set\\s*+\\()|\\s)\\s*+"
                            + "(?:JavaVersion\\.VERSION_|JavaVersion\\.toVersion\\(\\s*)?"
                            + "[\"']?(?:1[._])?(\\d{1,2})\\b");
    private static final Pattern VENDOR = Pattern.compile("JvmVendorSpec\\.([A-Z_]+)");
    private static final String OUR_VENDOR = "ADOPTIUM";
    private static final int LONGEST_VERSION = 500;

    private final FilePlaces places;
    private final TreeMap<Integer, List<Place>> toolchains = new TreeMap<>();
    private final TreeMap<Integer, List<Place>> compatible = new TreeMap<>();
    private final List<Computed> computed = new ArrayList<>();
    // One text for each block, which every version in it asks for its vendor.
    private final Map<String, String> vendors = new IdentityHashMap<>();
    private Optional<Integer> daemon = Optional.empty();
    private Optional<Daemon> otherDaemon = Optional.empty();
    private Place daemonAt;

    /**
     * Reads what the scripts and the daemon's file ask.
     *
     * @param files the build's files
     * @param root the checkout
     * @param places how a place is written
     */
    JavaNeeds(BuildFiles files, Path root, FilePlaces places) {
        this.places = places;
        this.daemonAt = places.of(root.resolve(DAEMON), 0);
        PropertiesFile.read(root.resolve(DAEMON)).ifPresent(file -> readDaemon(root, file));
        for (Script script : files.scripts()) {
            Catalog catalog = files.catalog(script);
            for (Matcher one : script.find(OF)) {
                takeCalled(script, one, catalog);
            }
            for (Matcher one : script.find(MAPPED)) {
                take(script, one.start(), 0, script.before(one.start()), catalog);
            }
            for (Matcher one : script.find(COMPATIBILITY)) {
                number(one.group(1))
                        .ifPresent(major -> note(compatible, major, at(script, one.start())));
            }
        }
    }

    /** The toolchains whose version, or whose vendor's JDK, only Gradle can get. */
    List<Computed> computed() {
        return List.copyOf(computed);
    }

    /** The JDK of Gradle's daemon, where only Gradle can get it. */
    Optional<Daemon> daemon() {
        return otherDaemon;
    }

    /**
     * The JDK Gradle runs on and those beside it, each as a package until it is looked up.
     *
     * @param gradle what the build's Gradle runs on
     * @param otherwise the place of the JDK nothing asks for
     */
    List<Finding> findings(GradleJava gradle, Place otherwise) {
        Map<Integer, Place> beside = new HashMap<>();
        toolchains.forEach((major, at) -> beside.put(major, at.getFirst()));
        daemon.ifPresent(major -> beside.putIfAbsent(major, daemonAt));
        if (toolchains.isEmpty() && computed.isEmpty()) {
            compatible.forEach(
                    (major, place) -> {
                        if (!gradle.runsOn(major)) {
                            beside.putIfAbsent(major, place.getFirst());
                        }
                    });
        }
        int main;
        Place at;
        String why;
        Optional<Integer> toolchain = newest(toolchains, gradle);
        Optional<Integer> compatibility = newest(compatible, gradle);
        if (daemon.filter(gradle::runsOn).isPresent()) {
            main = daemon.get();
            at = daemonAt;
            why = "the JDK the checkout pins for Gradle's daemon";
        } else if (toolchain.isPresent()) {
            main = toolchain.get();
            at = first(toolchains, main);
            why = "the newest toolchain the build asks for that this Gradle runs on";
        } else if (compatibility.isPresent()) {
            main = compatibility.get();
            at = first(compatible, main);
            why = "the Java the build compiles for, which this Gradle runs on";
        } else {
            main = gradle.newestLongTerm();
            at = otherwise;
            why = "the newest JDK with long-term support this Gradle runs on";
        }
        List<Finding> all = new ArrayList<>(jdk(MAIN, main, at, why));
        for (int major : new TreeSet<>(beside.keySet())) {
            if (major != main) {
                all.addAll(
                        jdk(
                                TOOLCHAIN + major,
                                major,
                                place(beside, major),
                                "a JDK the build asks for by its version"));
            }
        }
        return all;
    }

    /**
     * The JDKs among the findings as tools, each with every place that asks for its release. A
     * distribution's package sets one up before any lookup.
     *
     * @param findings what {@link #findings} answered
     */
    List<Tool> tools(List<Finding> findings) {
        List<Tool> all = new ArrayList<>();
        for (Finding jdk : findings) {
            if (!jdk.key().equals(MAIN) && !jdk.key().startsWith(TOOLCHAIN)) {
                continue;
            }
            int major = Integer.parseInt(jdk.value());
            String name = "package." + packageOf(major);
            List<Finding> packages =
                    findings.stream().filter(one -> one.key().equals(name)).toList();
            all.add(
                    Tools.tool(
                            JAVA,
                            "Java",
                            packages.isEmpty() ? "" : jdk.value(),
                            packages.isEmpty() ? Tools.NOT_LOOKED_UP : "",
                            asks(major),
                            packages));
        }
        return all;
    }

    private List<ToolAsk> asks(int major) {
        List<Place> asking = new ArrayList<>();
        daemon.filter(asked -> asked == major).ifPresent(asked -> asking.add(daemonAt));
        asking.addAll(toolchains.getOrDefault(major, List.of()));
        asking.addAll(compatible.getOrDefault(major, List.of()));
        return asking.stream()
                .flatMap(at -> Tools.ask(Integer.toString(major), at).stream())
                .toList();
    }

    private static Optional<Integer> newest(
            TreeMap<Integer, List<Place>> asked, GradleJava gradle) {
        return asked.descendingKeySet().stream().filter(gradle::runsOn).findFirst();
    }

    private static void note(Map<Integer, List<Place>> asked, int major, Place at) {
        asked.computeIfAbsent(major, first -> new ArrayList<>()).add(at);
    }

    private static Place first(Map<Integer, List<Place>> asked, int major) {
        return Objects.requireNonNull(asked.get(major), "a version asked somewhere").getFirst();
    }

    private static Place place(Map<Integer, Place> asked, int major) {
        return Objects.requireNonNull(asked.get(major), "a version asked somewhere");
    }

    // The distribution packages only the long-term releases, so another has no package to fall to.
    private static List<Finding> jdk(String key, int major, Place at, String why) {
        Finding asked = Answers.tool(key, String.valueOf(major), at, why);
        return GradleJava.LONG_TERM.contains(major)
                ? List.of(asked, Answers.imagePackage(packageOf(major), at, why))
                : List.of(asked);
    }

    /** The distribution's package of a JDK. */
    static String packageOf(int major) {
        return "openjdk-" + major + "-jdk-headless";
    }

    private void readDaemon(Path root, PropertiesFile file) {
        daemonAt = places.of(root.resolve(DAEMON), file.line("toolchainVersion"));
        daemon = file.value("toolchainVersion").flatMap(JavaNeeds::number);
        String vendor = file.value("toolchainVendor").orElse(OUR_VENDOR);
        if (!vendor.equalsIgnoreCase(OUR_VENDOR)) {
            // Gradle takes no other vendor's in its place, so none is installed for it.
            daemon = Optional.empty();
            otherDaemon =
                    Optional.of(
                            new Daemon(
                                    daemonAt,
                                    vendor.replaceAll("[^\\w .-]", ""),
                                    Stream.of("X86_64", "AARCH64")
                                            .flatMap(
                                                    machine ->
                                                            file
                                                                    .value(
                                                                            "toolchainUrl.LINUX."
                                                                                    + machine)
                                                                    .stream())
                                            .toList()));
        }
    }

    // In libs.versions.jdk.map { JavaLanguageVersion.of(it) } the version stands before the block.
    private void takeCalled(Script script, Matcher of, Catalog catalog) {
        int open = of.start(1);
        String argument = script.close(open) - open > LONGEST_VERSION ? "" : script.inside(open);
        List<String> blocks = script.blocksAt(of.start());
        if (argument.startsWith("it") && !blocks.isEmpty()) {
            take(script, of.start(), 1, blocks.getLast(), catalog);
        } else {
            take(script, of.start(), 0, argument, catalog);
        }
    }

    private void take(Script script, int offset, int out, String version, Catalog catalog) {
        String vendor =
                vendors.computeIfAbsent(
                        script.own(offset, out),
                        own -> {
                            Matcher named = VENDOR.matcher(own);
                            return named.find() ? named.group(1) : OUR_VENDOR;
                        });
        if (!vendor.equals(OUR_VENDOR)) {
            computed.add(new Computed(at(script, offset), "JvmVendorSpec." + vendor));
            return;
        }
        Optional<Integer> literal = number(version);
        if (literal.isPresent()) {
            note(toolchains, literal.get(), at(script, offset));
            return;
        }
        Matcher named = IN_CATALOG.matcher(version);
        Optional<Catalog.Entry> entry =
                named.find()
                        ? catalog.version(named.group(1) != null ? named.group(1) : named.group(2))
                        : Optional.empty();
        Optional<Integer> cataloged = entry.map(Catalog.Entry::value).flatMap(JavaNeeds::number);
        if (cataloged.isPresent()) {
            note(
                    toolchains,
                    cataloged.get(),
                    places.of(catalog.file(), entry.orElseThrow().line()));
        } else {
            computed.add(new Computed(at(script, offset), ""));
        }
    }

    private Place at(Script script, int offset) {
        return places.of(script.file(), script.line(offset));
    }

    private static Optional<Integer> number(String written) {
        Matcher number = NUMBER.matcher(written.strip());
        return number.matches()
                ? Optional.of(Integer.parseInt(number.group(1)))
                        .filter(n -> n >= LOWEST && n <= HIGHEST)
                : Optional.empty();
    }
}
