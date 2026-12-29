package org.fuin.porelo.ecosystem.maven;

import static java.util.stream.Collectors.joining;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.COMPILER;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.ENFORCER;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.configurations;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.location;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.managedConfigurations;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.propertyPlace;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.rule;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.usedConfigurations;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.usedConfigurationsAbsent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.apache.maven.model.Model;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.api.ToolAsk;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Tools;
import org.fuin.porelo.ecosystem.shared.UnknownValue;
import org.jspecify.annotations.Nullable;

/** The Java release a build asks for, from all its poms state together, and the JDK package. */
final class JavaUse {
    /** The adapter's own: what another adapter reads of the same checkout may differ. */
    static final String KEY = "maven.java.version";

    /** The key of the JDK among the tools. */
    static final String TOOL = "java";

    private static final Pattern PACKAGED =
            Pattern.compile("package\\.openjdk-(\\d+)-jdk-headless");

    // The JDKs Ubuntu 24.04, Porelo's default image, packages, as measured; a JDK compiles older
    // releases.
    private static final int HIGHEST_MAJOR = 9999;
    private static final String JAVA_BEYOND_STATED = "java.unread";
    private static final List<Integer> PACKAGED_JDKS = List.of(8, 11, 17, 21, 25);

    private record StatedJava(JavaNeed need, Place place, String source) {}

    private final List<ToolAsk> asks = new ArrayList<>();
    private final List<StatedJava> javaStated = new ArrayList<>();
    private @Nullable Finding javaUnknown;

    // The compiler's level names only the bytecode, so a build's enforcer can ask for a higher JDK.
    void read(Model model, Places places) {
        readJavaLevel(model, places);
        // What the build runs: the model read holds pluginManagement apart, so a rule stated in the
        // plugin itself overrides a managed one, and a managed one binds a plugin stating none.
        List<Xpp3Dom> stated = rules(usedConfigurations(model, ENFORCER));
        if (stated.isEmpty() && !usedConfigurationsAbsent(model, ENFORCER)) {
            stated = rules(managedConfigurations(model, ENFORCER));
        }
        for (Xpp3Dom version : stated) {
            if (version.getValue() != null) {
                takeJava(version.getValue(), places.of(location(version)), "the enforcer's rule");
            }
        }
    }

    /**
     * The Java release and the JDK package, always one: a pom means a Maven, which runs on a JDK.
     *
     * @param unread the first pom or parent that went unread, which may ask for a release; null
     *     when every one was read
     * @param unreadAt where that one stands, or where nothing is asked
     * @param nothingAsked where a JDK stands when nothing asks for a release
     */
    List<Finding> findings(@Nullable UnknownValue unread, Place unreadAt, Place nothingAsked) {
        List<Finding> all = new ArrayList<>();
        if (!javaStated.isEmpty()) {
            all.addAll(javaAndItsPackage());
            if (javaUnknown != null) {
                all.add(
                        new Finding(
                                Finding.Part.TOOLS,
                                JAVA_BEYOND_STATED,
                                "",
                                javaUnknown.file(),
                                javaUnknown.line(),
                                javaUnknown.origin(),
                                true,
                                javaUnknown.note()));
            } else if (unread != null) {
                all.add(
                        Answers.unknown(
                                Finding.Part.TOOLS,
                                JAVA_BEYOND_STATED,
                                unreadAt,
                                unread.what()
                                        + " went unread and may set a limit on the JDK as well"));
            }
        } else if (javaUnknown != null) {
            all.add(javaUnknown);
            all.add(standIn(javaUnknown, "the release is not known"));
        } else if (unread != null) {
            Finding java =
                    Answers.unknown(
                            Finding.Part.TOOLS,
                            KEY,
                            unreadAt,
                            "no pom read asks for a Java release, and "
                                    + unread.what()
                                    + ", which went unread, may; building the project once on this"
                                    + " machine fills the local repository, and a new detection"
                                    + " answers it");
            all.add(java);
            all.add(standIn(java, "what " + unread.what() + " asks is not known"));
        } else {
            all.add(
                    Answers.tool(
                            "package.default-jdk-headless",
                            "default-jdk-headless",
                            nothingAsked,
                            "Maven runs on a JDK, and no Java release is asked for"));
        }
        return all;
    }

    /**
     * The JDK as a tool, in the release of the package that sets it up until a lookup finds one.
     *
     * @param findings what {@link #findings} answered
     * @param pinned what the poms pin, which asks too
     */
    Tool tool(List<Finding> findings, List<ToolAsk> pinned) {
        List<Finding> packages =
                findings.stream()
                        .filter(one -> !one.unknown() && one.key().startsWith("package."))
                        .toList();
        // The JDK a default package brings is chosen by nobody, so no release is named.
        String release =
                packages.stream()
                        .map(one -> PACKAGED.matcher(one.key()))
                        .filter(Matcher::matches)
                        .map(one -> one.group(1))
                        .findFirst()
                        .orElse("");
        String unknown =
                findings.stream()
                        .filter(one -> one.unknown() && one.key().equals(KEY))
                        .map(JavaUse::said)
                        .findFirst()
                        .orElse(javaUnknown == null ? "" : said(javaUnknown));
        return Tools.tool(
                TOOL,
                "Java",
                release,
                packages.isEmpty() && unknown.isEmpty() ? Tools.NOT_LOOKED_UP : unknown,
                Stream.concat(asks.stream(), pinned.stream()).toList(),
                packages);
    }

    /** Whether a JDK's release meets what a place asks; one that cannot be compared is met. */
    static boolean meets(ToolAsk ask, String release) {
        return JavaNeed.of(ask.value())
                .map(need -> need.allows(Integer.parseInt(release)))
                .orElse(true);
    }

    private static String said(Finding unknown) {
        return unknown.file() + ":" + unknown.line() + ": " + unknown.note();
    }

    /** The Java asked for and its package, from all a build states together. */
    private List<Finding> javaAndItsPackage() {
        List<JavaNeed> needs = javaStated.stream().map(StatedJava::need).toList();
        int floor = needs.stream().mapToInt(JavaNeed::lowest).max().orElse(0);
        OptionalInt chosen = lowestMeeting(needs, floor);
        if (chosen.isEmpty()) {
            StatedJava highest =
                    javaStated.stream()
                            .max(Comparator.comparingInt(s -> s.need().lowest()))
                            .orElseThrow();
            Finding none =
                    Answers.unknown(
                            Finding.Part.TOOLS,
                            KEY,
                            highest.place(),
                            "no JDK meets " + statedBy(needs));
            return floor == 0
                    ? List.of(none, standIn(none, "no JDK meets " + statedBy(needs)))
                    : List.of(none, jdkPackage(none, floor, needs));
        }
        int major = chosen.getAsInt();
        StatedJava binding =
                javaStated.stream()
                        .filter(s -> !s.need().allows(major - 1))
                        .findFirst()
                        .orElse(javaStated.get(0));
        Finding java =
                Answers.tool(
                        KEY, Integer.toString(major), binding.place(), "from " + binding.source());
        return List.of(java, jdkPackage(java, major, needs));
    }

    // With no floor stated, what is packaged goes first; 7 for (,7] is still its answer.
    private static OptionalInt lowestMeeting(List<JavaNeed> needs, int floor) {
        IntPredicate meets = major -> needs.stream().allMatch(need -> need.allows(major));
        if (floor > 0) {
            return IntStream.rangeClosed(floor, HIGHEST_MAJOR).filter(meets).findFirst();
        }
        OptionalInt packaged =
                PACKAGED_JDKS.stream().mapToInt(Integer::intValue).filter(meets).findFirst();
        return packaged.isPresent()
                ? packaged
                : IntStream.rangeClosed(1, HIGHEST_MAJOR).filter(meets).max();
    }

    // Maven runs on a JDK, and the highest packaged compiles every release a lower one does.
    private static Finding standIn(Finding asked, String why) {
        int highest = PACKAGED_JDKS.get(PACKAGED_JDKS.size() - 1);
        return PackageBeside.of(
                asked,
                "openjdk-" + highest + "-jdk-headless",
                false,
                "stands in, since Maven needs a JDK and "
                        + why
                        + "; the highest JDK packaged builds any release up to its own");
    }

    private static Finding jdkPackage(Finding asked, int major, List<JavaNeed> needs) {
        for (int packaged : PACKAGED_JDKS) {
            if (needs.stream().allMatch(need -> need.allows(packaged))) {
                return PackageBeside.of(
                        asked,
                        "openjdk-" + packaged + "-jdk-headless",
                        false,
                        "the lowest JDK packaged that meets " + statedBy(needs));
            }
        }
        return PackageBeside.of(
                asked,
                "openjdk-" + major + "-jdk-headless",
                true,
                "no JDK known to be packaged meets " + statedBy(needs));
    }

    private static String statedBy(List<JavaNeed> needs) {
        return needs.stream().map(JavaNeed::written).distinct().collect(joining(" and "));
    }

    private void readJavaLevel(Model model, Places places) {
        boolean found = false;
        for (Xpp3Dom configuration : configurations(model, COMPILER)) {
            for (String name : List.of("release", "target", "source")) {
                Xpp3Dom value = configuration.getChild(name);
                if (value != null && value.getValue() != null) {
                    takeJava(
                            value.getValue(), places.of(location(value)), "the compiler's " + name);
                    found = true;
                }
            }
        }
        if (found) {
            return;
        }
        for (String name :
                List.of(
                        "maven.compiler.release",
                        "maven.compiler.target",
                        "maven.compiler.source",
                        "java.version")) {
            String value = model.getProperties().getProperty(name);
            if (value != null) {
                takeJava(value, propertyPlace(model, name, places), "the property " + name);
                return;
            }
        }
    }

    // The highest of all modules: that JDK builds them all, and a lower one does not.
    private void takeJava(String written, Place place, String source) {
        asks.addAll(Tools.ask(written, place).stream().toList());
        if (written.contains("${")) {
            javaUnknown =
                    Answers.unknown(
                            Finding.Part.TOOLS,
                            KEY,
                            place,
                            source + " is written as " + written + ", which nothing read fills in");
            return;
        }
        Optional<JavaNeed> need = JavaNeed.of(written);
        if (need.isPresent()) {
            javaStated.add(new StatedJava(need.get(), place, source));
        } else {
            javaUnknown =
                    Answers.unknown(
                            Finding.Part.TOOLS,
                            KEY,
                            place,
                            source + " is written as " + written + ", which names no version");
        }
    }

    private static List<Xpp3Dom> rules(List<Xpp3Dom> configurations) {
        return configurations.stream()
                .map(configuration -> rule(configuration, "requireJavaVersion"))
                .filter(Objects::nonNull)
                .toList();
    }
}
