package org.fuin.porelo.ecosystem.maven;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Resolution;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.JdkDownloads;
import org.fuin.porelo.ecosystem.shared.JdkLines;
import org.fuin.porelo.ecosystem.shared.JdkPin;
import org.fuin.porelo.ecosystem.shared.Lookup;
import org.fuin.porelo.ecosystem.shared.Processor;
import org.fuin.porelo.ecosystem.shared.ShfmtDownloads;
import org.fuin.porelo.ecosystem.shared.ToolArchives;
import org.fuin.porelo.ecosystem.shared.ToolDownload;
import org.fuin.porelo.ecosystem.shared.ToolLines;
import org.fuin.porelo.ecosystem.shared.ToolUnavailable;
import org.fuin.porelo.ecosystem.shared.VendorFetch;

/**
 * What a project asks, made exact: {@code Detect}'s answer with each tool's distribution package
 * replaced by lines that fetch the newest stable version. A tool whose vendor gives no usable
 * answer keeps its package, with a note saying what was asked, so a project is never left with
 * none.
 */
final class ToolResolver {
    // Asked for nothing, a build still needs a JDK: the newest with long-term support, as measured.
    private static final int NO_JAVA_ASKED = 25;

    private static final Pattern MAJOR = Pattern.compile("\\d{1,4}");
    private static final String MIRROR_OF = "extension.mirrorOf.";
    // Only what cannot leave the quotes of the image's line, nor reach another host.
    private static final Pattern PLAIN_HTTPS =
            Pattern.compile("https://[A-Za-z0-9.-]+(:(\\d{1,5}))?(/[A-Za-z0-9._~/+-]*)?");
    private static final int HIGHEST_PORT = 65_535;

    private static final String JAVA = JavaUse.KEY;
    private static final String PIN = "jdk.pin.";
    private static final Predicate<Finding> JDK_PACKAGES =
            f ->
                    f.key().equals("package.default-jdk-headless")
                            || (f.key().startsWith("package.openjdk-")
                                    && f.key().endsWith("-jdk-headless"));

    private final JdkDownloads jdks;
    private final MavenDownloads mavens;
    private final ShfmtDownloads shfmts;

    ToolResolver(VendorFetch fetch) {
        this.jdks = new JdkDownloads(fetch);
        this.mavens = new MavenDownloads(fetch);
        this.shfmts = new ShfmtDownloads(fetch);
    }

    /** Whether a finding is a distribution's JDK. */
    static boolean isJdkPackage(Finding finding) {
        return JDK_PACKAGES.test(finding);
    }

    /** Answers what replaces {@code findings} and {@code tools}. */
    Resolution resolve(List<Finding> findings, List<Tool> tools) {
        Lookup lookup = new Lookup(tools);
        List<Finding> all = new ArrayList<>(findings);
        Optional<Finding> java = find(findings, JAVA);
        boolean noMajor =
                java.filter(f -> !f.unknown() && !MAJOR.matcher(f.value()).matches()).isPresent();
        int major = noMajor ? NO_JAVA_ASKED : askedJava(findings);
        boolean plainlyAsked =
                java.filter(f -> !f.unknown() && MAJOR.matcher(f.value()).matches()).isPresent();
        Pinned pinned = resolvePins(all, plainlyAsked ? major : 0, lookup);
        if (pinned == Pinned.NONE && !noMajor) {
            resolveJava(all, major, lookup);
        }
        if (find(findings, "package.maven").isPresent()) {
            resolveMaven(all, lookup);
        }
        if (find(findings, "graalvm.version").isPresent() && pinned != Pinned.GRAALVM) {
            if (noMajor || javaContradicts(all)) {
                lookup.failed(ToolNeeds.GRAALVM, "the Java release it is needed for is not known");
            } else if (JdkLines.anyUnpacked(all)) {
                resolveGraalvm(all, major, lookup);
            } else {
                // Its java would stand first on the path, before the distribution's JDK.
                lookup.failed(
                        ToolNeeds.GRAALVM,
                        "GraalVM for Java " + major + " is fetched only beside a JDK fetched too");
                noted(
                        all,
                        f -> f.key().equals("graalvm.version"),
                        "GraalVM for Java " + major,
                        new ToolUnavailable("it is fetched only beside a JDK fetched too"),
                        true);
            }
        }
        if (find(findings, "graalvm.version").isEmpty() && pinned != Pinned.GRAALVM) {
            // Only a pin names it then.
            lookup.failed(ToolNeeds.GRAALVM, "the GraalVM a pom pins is not taken");
        }
        find(findings, "shfmt.version")
                .filter(f -> !f.unknown())
                .ifPresent(asked -> resolveShfmt(all, asked, lookup));
        return lookup.answer(all);
    }

    private void resolveShfmt(List<Finding> all, Finding asked, Lookup lookup) {
        try {
            ToolArchives shfmt = shfmts.shfmt(asked.value());
            Finding line =
                    Answers.line(
                            asked,
                            "run.4-shfmt",
                            ToolLines.installProgram("shfmt", shfmt),
                            shfmt.said("shfmt %s, the version Spotless is pinned to"));
            all.add(line);
            lookup.found(ShfmtUse.TOOL, shfmt, List.of(line));
            // Spotless takes that one version and no other.
            lookup.checked(ShfmtUse.TOOL, (ask, version) -> ask.value().equals(version));
            uneven(all, "shfmt.version", shfmt, "shfmt %s");
        } catch (ToolUnavailable e) {
            lookup.failed(ShfmtUse.TOOL, Answers.missed("shfmt " + asked.value(), e));
            // A distribution's shfmt is another version, which Spotless refuses.
            replace(
                    all,
                    f -> f.key().equals("shfmt.version"),
                    f -> Answers.notFound(f, "shfmt " + asked.value(), e, true));
        }
    }

    private static int askedJava(List<Finding> findings) {
        return find(findings, JAVA)
                .filter(f -> !f.unknown())
                .map(f -> Integer.parseInt(f.value()))
                .orElse(NO_JAVA_ASKED);
    }

    private enum Pinned {
        NONE,
        JDK,
        GRAALVM,
        UNSETTLED
    }

    // The checkout's own pin wins over any vendor's newest, when it builds the release asked.
    private static Pinned resolvePins(List<Finding> all, int floor, Lookup lookup) {
        List<Finding> pins =
                all.stream().filter(f -> f.key().startsWith(PIN) && !f.unknown()).toList();
        Map<Finding, JdkPin> fitting = new LinkedHashMap<>();
        for (Finding pin : pins) {
            String[] parts = pin.value().split(" ", 2);
            try {
                JdkPin read = JdkPin.of(parts[0], parts.length > 1 ? parts[1] : "");
                if (read.major() >= floor) {
                    fitting.put(pin, read);
                } else {
                    annotate(
                            all,
                            pin,
                            false,
                            "not taken: Java " + floor + " is asked, which it does not build");
                }
            } catch (ToolUnavailable e) {
                annotate(all, pin, true, "not taken: " + e.getMessage());
                lookup.also(
                        JavaUse.TOOL,
                        pin.file()
                                + ":"
                                + pin.line()
                                + ": the JDK pinned here is not taken: "
                                + e.getMessage());
            }
        }
        if (fitting.isEmpty()) {
            return Pinned.NONE;
        }
        List<JdkPin> read = List.copyOf(fitting.values());
        boolean one =
                read.size() == 1
                        || read.size() == 2
                                && read.getFirst().isForTheOtherProcessor(read.getLast());
        if (!one) {
            fitting.keySet()
                    .forEach(
                            pin ->
                                    annotate(
                                            all,
                                            pin,
                                            true,
                                            "one of "
                                                    + fitting.size()
                                                    + " JDKs the poms pin, and which one the build"
                                                    + " takes is not read"));
            lookup.also(
                    JavaUse.TOOL,
                    "the poms pin "
                            + fitting.size()
                            + " JDKs, and which one the build takes is not read");
            return Pinned.UNSETTLED;
        }
        JdkPin pin = read.getFirst();
        ToolArchives jdk =
                new ToolArchives(pinned(read, Processor.X86_64), pinned(read, Processor.ARM64));
        fitting.keySet().forEach(asked -> uneven(all, asked.key(), jdk, "taken"));
        Finding at = fitting.keySet().iterator().next();
        String where =
                jdk.said(
                        fitting.keySet().stream()
                                .map(Finding::note)
                                .collect(Collectors.joining("; ")));
        all.removeIf(JDK_PACKAGES);
        int before = all.size();
        String folder = JdkLines.pinned(pin.vendor(), pin.download().version());
        all.add(JdkLines.unpacked(at, folder, jdk, where));
        all.addAll(JdkLines.home(at, folder, where));
        if (pin.vendor().equals("GraalVM")) {
            all.add(Answers.line(at, "env.GRAALVM_HOME", "/opt/" + folder, where));
        }
        String release = Integer.toString(pin.major());
        List<Finding> added = all.subList(before, all.size());
        lookup.found(Lookup.is(JavaUse.TOOL), jdk, release, added);
        lookup.checked(JavaUse.TOOL, JavaUse::meets);
        if (pin.vendor().equals("GraalVM")) {
            lookup.found(Lookup.is(ToolNeeds.GRAALVM), jdk, release, added);
            return Pinned.GRAALVM;
        }
        return Pinned.JDK;
    }

    private static ToolArchives.Archive pinned(List<JdkPin> pins, Processor processor) {
        return pins.stream()
                .filter(pin -> pin.processor() == processor)
                .<ToolArchives.Archive>map(pin -> new ToolArchives.Found(pin.download()))
                .findFirst()
                .orElseGet(
                        () ->
                                new ToolArchives.Missing(
                                        "the pom pins no JDK for " + processor.shown()));
    }

    // The prompt shows a tool's note but no image line's, so what differs is said at the tool too.
    private static void uneven(List<Finding> all, String key, ToolArchives tool, String said) {
        if (tool.uneven()) {
            find(all, key).ifPresent(at -> annotate(all, at, false, tool.said(said)));
        }
    }

    private static void annotate(List<Finding> all, Finding which, boolean unknown, String why) {
        all.replaceAll(
                f ->
                        f.equals(which)
                                ? new Finding(
                                        f.part(),
                                        f.key(),
                                        unknown ? "" : f.value(),
                                        f.file(),
                                        f.line(),
                                        f.origin(),
                                        unknown || f.unknown(),
                                        // An unknown holds no value, so the pin stays in the note.
                                        f.note()
                                                + (unknown ? " (" + f.value() + ")" : "")
                                                + "; "
                                                + why)
                                : f);
    }

    private void resolveJava(List<Finding> all, int major, Lookup lookup) {
        Predicate<Finding> packages = JDK_PACKAGES;
        Optional<Finding> anchor = all.stream().filter(packages).findFirst();
        if (anchor.isEmpty() || anchor.get().unknown() && javaContradicts(all)) {
            return;
        }
        try {
            ToolArchives jdk = jdks.temurin(major);
            all.removeIf(packages);
            Finding at = anchor.get();
            String temurin = "Temurin %s for Java " + major;
            String where = jdk.said(temurin);
            String folder = JdkLines.newest("Temurin", major);
            List<Finding> lines = new ArrayList<>();
            lines.add(JdkLines.unpacked(at, folder, jdk, where));
            lines.addAll(JdkLines.home(at, folder, where));
            all.addAll(lines);
            lookup.found(Lookup.is(JavaUse.TOOL), jdk, Integer.toString(major), lines);
            if (jdk.uneven() && find(all, JAVA).isEmpty()) {
                // With no release asked, no tool would tell the person.
                all.add(Answers.line(at, JAVA, Integer.toString(major), at.note()));
            }
            uneven(all, JAVA, jdk, temurin);
        } catch (ToolUnavailable e) {
            // A package that stands is the release asked, or what Detect said of it.
            if (e.openJdk() || anchor.get().unknown()) {
                lookup.failed(JavaUse.TOOL, Answers.missed("Java " + major, e));
            }
            if (e.openJdk()) {
                // A distribution's package of that release is no less open, and its version is not
                // read.
                String why = "Java " + major + " was asked, and not found: " + e.getMessage();
                all.stream().filter(packages).toList().forEach(p -> annotate(all, p, true, why));
            } else {
                noted(all, packages, "Java " + major, e, false);
            }
        }
    }

    // Limits no JDK meets name no JDK to fetch: Detect's unknown stands.
    private static boolean javaContradicts(List<Finding> all) {
        return find(all, JAVA).filter(Finding::unknown).isPresent();
    }

    private void resolveMaven(List<Finding> all, Lookup lookup) {
        Finding asked = find(all, "maven.version").orElse(null);
        String range = asked == null || asked.unknown() ? "" : asked.value();
        Predicate<Finding> packages = f -> f.key().equals("package.maven");
        Optional<Mirror> mirror = mirrorOfCentral(all);
        try {
            ToolDownload maven =
                    mavens.maven(range, mirror.map(Mirror::url).orElse(MavenDownloads.CENTRAL));
            Finding at = find(all, "package.maven").orElseThrow();
            all.removeIf(packages);
            String where =
                    "Maven "
                            + maven.version()
                            + mirror.map(m -> ", through mirror " + m.id()).orElse("");
            List<Finding> lines =
                    List.of(
                            Answers.line(
                                    at, "run.3-maven", ToolLines.install("maven", maven), where),
                            Answers.line(at, "env.MAVEN_HOME", "/opt/maven", where));
            all.addAll(lines);
            lookup.found(MavenVersion.TOOL, maven.version(), lines);
            lookup.checked(MavenVersion.TOOL, MavenVersion::meets);
        } catch (ToolUnavailable e) {
            String wanted = ("Maven " + range).strip();
            noted(all, packages, wanted, e, false);
            // The distribution's Maven stands in, in a version not read here.
            lookup.settled(
                    Lookup.is(MavenVersion.TOOL),
                    "",
                    range.isEmpty() ? "" : Answers.missed(wanted, e),
                    all.stream().filter(packages).toList());
        }
    }

    private record Mirror(String id, String url) {}

    // The mirror the person's Maven reaches Central through, as Maven picks it: one naming central
    // alone first, then the first pattern taking it in the settings' order. It is used only when
    // its
    // URL can stand in a shell line and be fetched; otherwise Maven comes from Central itself.
    private static Optional<Mirror> mirrorOfCentral(List<Finding> all) {
        List<Finding> mirrors =
                all.stream().filter(f -> f.key().startsWith(MIRROR_OF) && !f.unknown()).toList();
        Optional<Finding> taking =
                mirrors.stream()
                        .filter(f -> f.value().equals("central"))
                        .findFirst()
                        .or(
                                () ->
                                        mirrors.stream()
                                                .filter(f -> takesCentral(f.value()))
                                                .findFirst());
        return taking.flatMap(
                takes -> {
                    String id = takes.key().substring(MIRROR_OF.length());
                    return find(all, "repository." + id)
                            .filter(f -> !f.unknown())
                            .map(Finding::value)
                            .filter(ToolResolver::plainHttps)
                            .map(u -> new Mirror(id, u.endsWith("/") ? u : u + "/"));
                });
    }

    private static boolean takesCentral(String pattern) {
        List<String> parts = List.of(pattern.split(","));
        return !parts.contains("!central")
                && (parts.contains("*")
                        || parts.contains("external:*")
                        || parts.contains("central"));
    }

    private static boolean plainHttps(String url) {
        Matcher plain = PLAIN_HTTPS.matcher(url);
        if (!plain.matches()) {
            return false;
        }
        String port = plain.group(2);
        return port == null
                || Integer.parseInt(port) >= 1 && Integer.parseInt(port) <= HIGHEST_PORT;
    }

    private void resolveGraalvm(List<Finding> all, int major, Lookup lookup) {
        Finding at = find(all, "graalvm.version").orElseThrow();
        try {
            ToolArchives graalvm = jdks.graalvm(major);
            String asked = "GraalVM %s for Java " + major;
            String where = graalvm.said(asked);
            String folder = JdkLines.newest("GraalVM", major);
            int before = all.size();
            all.add(JdkLines.unpacked(at, folder, graalvm, where));
            // After the project's JDK is linked, so that one's java stays the first.
            all.add(JdkLines.beside(at, folder, where));
            all.add(Answers.line(at, "env.GRAALVM_HOME", "/opt/" + folder, where));
            lookup.found(
                    Lookup.is(ToolNeeds.GRAALVM),
                    graalvm,
                    Integer.toString(major),
                    all.subList(before, all.size()));
            uneven(all, "graalvm.version", graalvm, asked);
        } catch (ToolUnavailable e) {
            lookup.failed(ToolNeeds.GRAALVM, Answers.missed("GraalVM for Java " + major, e));
            // No package stands in for it, so it is left unknown.
            noted(
                    all,
                    f -> f.key().equals("graalvm.version"),
                    "GraalVM for Java " + major,
                    e,
                    true);
        }
    }

    private static void noted(
            List<Finding> all,
            Predicate<Finding> which,
            String asked,
            ToolUnavailable why,
            boolean unknown) {
        replace(all, which, f -> Answers.notFound(f, asked, why, unknown));
    }

    private static void replace(
            List<Finding> all, Predicate<Finding> which, UnaryOperator<Finding> by) {
        all.replaceAll(f -> which.test(f) ? by.apply(f) : f);
    }

    private static Optional<Finding> find(List<Finding> findings, String key) {
        return findings.stream().filter(f -> f.key().equals(key)).findFirst();
    }
}
