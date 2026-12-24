package org.fuin.porelo.ecosystem.maven;

import static org.fuin.porelo.ecosystem.maven.PluginSettings.EXEC;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.NATIVE;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.configurations;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.location;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.settings;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.used;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.maven.model.Model;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.Profile;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Place;
import org.jspecify.annotations.Nullable;

/**
 * What the build's plugins run from the system: GraalVM for a native build, the packages plugins
 * run, exec-maven-plugin's executable; and what profiles left off would run.
 */
final class SystemPackages {
    // What a plugin runs from the system, as far as is known without running it; jdeb and
    // de.dentrassi's rpm plugin write their packages in Java and are not named.
    private static final Map<String, List<String>> PACKAGES =
            Map.of(
                    NATIVE,
                    List.of("gcc", "libc6-dev", "zlib1g-dev"),
                    "org.apache.maven.plugins:maven-gpg-plugin",
                    List.of("gnupg"),
                    "io.github.git-commit-id:git-commit-id-maven-plugin",
                    List.of("git"),
                    "pl.project13.maven:git-commit-id-plugin",
                    List.of("git"),
                    "org.codehaus.mojo:buildnumber-maven-plugin",
                    List.of("git"),
                    "org.codehaus.mojo:rpm-maven-plugin",
                    List.of("rpm"));

    // The package of Porelo's default image, Ubuntu 24.04, that installs a program run by
    // exec-maven-plugin, as Ubuntu's package contents for noble list its holder (python3 brings
    // python3-minimal, which holds it); a program not here is named, never guessed.
    private static final Map<String, String> HOLDS =
            Map.ofEntries(
                    Map.entry("protoc", "protobuf-compiler"),
                    Map.entry("git", "git"),
                    Map.entry("gpg", "gpg"),
                    Map.entry("make", "make"),
                    Map.entry("rpmbuild", "rpm"),
                    Map.entry("python3", "python3"),
                    Map.entry("node", "nodejs"),
                    Map.entry("npm", "npm"),
                    Map.entry("curl", "curl"),
                    Map.entry("unzip", "unzip"),
                    Map.entry("zip", "zip"));

    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([^${}]+)}");

    private final Path checkout;
    private final MachineCondition machineCondition;
    private final LeftOut leftOut;
    private @Nullable Finding nativeBuild;
    private final Map<String, Finding> packages = new LinkedHashMap<>();

    SystemPackages(Path checkout, LeftOut leftOut) {
        this.machineCondition = new MachineCondition(checkout);
        this.checkout = checkout;
        this.leftOut = leftOut;
    }

    /** Takes in what one model's build runs. */
    void read(Model model, Places places) {
        for (Plugin plugin : used(model)) {
            if (plugin.getKey().equals(NATIVE) && nativeBuild == null) {
                nativeBuild =
                        Answers.tool(
                                "graalvm.version",
                                "",
                                places.of(plugin.getLocation("")),
                                "native-maven-plugin builds with GraalVM's native-image");
            }
            for (String name : PACKAGES.getOrDefault(plugin.getKey(), List.of())) {
                packages.putIfAbsent(
                        name,
                        Answers.tool(
                                "package." + name,
                                name,
                                places.of(plugin.getLocation("")),
                                plugin.getArtifactId() + " runs it"));
            }
        }
        for (Xpp3Dom configuration : configurations(model, EXEC)) {
            Xpp3Dom executable = configuration.getChild("executable");
            if (executable != null && executable.getValue() != null) {
                takeExecutable(executable.getValue().strip(), places.of(location(executable)));
            }
        }
    }

    // An active profile's plugins stand in the build itself; what stays apart was left off.
    void readProfilesLeftOff(Model model, List<Profile> parentsLeftOff, Places places) {
        Set<String> running = used(model).stream().map(Plugin::getKey).collect(Collectors.toSet());
        Set<String> runningExecutables =
                configurations(model, EXEC).stream()
                        .map(configuration -> configuration.getChild("executable"))
                        .filter(e -> e != null && e.getValue() != null)
                        .map(e -> e.getValue().strip())
                        .collect(Collectors.toSet());
        List<Profile> leftOff = new ArrayList<>(model.getProfiles());
        leftOff.addAll(parentsLeftOff);
        for (Profile profile : leftOff) {
            if (profile.getBuild() == null) {
                continue;
            }
            for (Plugin plugin : profile.getBuild().getPlugins()) {
                if (plugin.getKey().equals(EXEC)) {
                    nameExecutablesLeftOff(model, profile, plugin, runningExecutables, places);
                } else if (!running.contains(plugin.getKey())
                        && (plugin.getKey().equals(NATIVE)
                                || PACKAGES.containsKey(plugin.getKey()))) {
                    leftOut.add(
                            places.of(plugin.getLocation("")),
                            offProfile(profile)
                                    + "; "
                                    + plugin.getArtifactId()
                                    + " in it "
                                    + (plugin.getKey().equals(NATIVE)
                                            ? "builds with GraalVM's native-image and "
                                            : "")
                                    + "runs "
                                    + String.join(
                                            ", ", PACKAGES.getOrDefault(plugin.getKey(), List.of()))
                                    + ", which the answer leaves out");
                }
            }
        }
    }

    /** GraalVM's finding for a native build, or null when none runs. */
    @Nullable Finding nativeBuild() {
        return nativeBuild;
    }

    /** The packages plugins run, each once, in the order first asked. */
    List<Finding> packages() {
        return new ArrayList<>(packages.values());
    }

    private void takeExecutable(String written, Place place) {
        // A JDK's own is named already, as this image's JDK.
        if (written.startsWith("${java.home}")) {
            return;
        }
        if (written.contains("${")) {
            String key = "package." + written;
            packages.putIfAbsent(
                    key,
                    Answers.unknown(
                            Finding.Part.TOOLS,
                            key,
                            place,
                            "exec-maven-plugin runs this, which nothing read fills in"));
            return;
        }
        // In the checkout it needs no package, and a JDK's or Maven's is named already.
        if (written.startsWith(".")
                || inCheckout(written)
                || written.equals("java")
                || written.equals("mvn")) {
            return;
        }
        String program = programName(written);
        String name = HOLDS.get(program);
        if (name == null) {
            leftOut.add(
                    place,
                    "exec-maven-plugin runs "
                            + program
                            + ", which no package known here holds; the image must provide it, or"
                            + " project.yml names its package");
            return;
        }
        packages.putIfAbsent(
                name,
                Answers.tool(
                        "package." + name,
                        name,
                        place,
                        "exec-maven-plugin runs " + program + ", which this package installs"));
    }

    // ${project.basedir} is filled in as the pom's own directory, inside the checkout.
    private boolean inCheckout(String written) {
        try {
            Path path = Path.of(written);
            return path.isAbsolute() && path.normalize().startsWith(checkout);
        } catch (InvalidPathException e) {
            return false;
        }
    }

    private static String programName(String written) {
        return written.substring(written.lastIndexOf('/') + 1);
    }

    private void nameExecutablesLeftOff(
            Model model, Profile profile, Plugin plugin, Set<String> running, Places places) {
        for (Xpp3Dom configuration : settings(plugin).toList()) {
            Xpp3Dom executable = configuration.getChild("executable");
            if (executable == null || executable.getValue() == null) {
                continue;
            }
            String written = filledIn(executable.getValue().strip(), model);
            if (running.contains(written)
                    || written.startsWith("${java.home}")
                    || written.equals("java")
                    || written.equals("mvn")) {
                continue;
            }
            leftOut.add(
                    places.of(location(executable)),
                    offProfile(profile)
                            + "; exec-maven-plugin in it runs "
                            + programName(written)
                            + ", and what that needs the answer leaves out");
        }
    }

    // A parent's profile is read as written, while what runs is filled in; the two are compared.
    private static String filledIn(String written, Model model) {
        return PROPERTY.matcher(written)
                .replaceAll(
                        found ->
                                Matcher.quoteReplacement(
                                        Objects.requireNonNullElse(
                                                valueOf(found.group(1), model), found.group())));
    }

    private static @Nullable String valueOf(String name, Model model) {
        return switch (name.startsWith("project.") ? name.substring(8) : name) {
            case "basedir" -> String.valueOf(model.getProjectDirectory());
            case "build.directory" ->
                    model.getBuild() == null ? null : model.getBuild().getDirectory();
            case "groupId" -> model.getGroupId();
            case "artifactId" -> model.getArtifactId();
            case "version" -> model.getVersion();
            default -> model.getProperties().getProperty(name);
        };
    }

    private String offProfile(Profile profile) {
        @Nullable String condition = machineCondition.of(profile.getActivation());
        if (condition != null) {
            return "profile "
                    + profile.getId()
                    + " is active only under a condition on "
                    + condition
                    + ", which depends on where the build runs";
        }
        return "profile "
                + profile.getId()
                + " is off unless the build's command turns it on (-P"
                + profile.getId()
                + ")";
    }
}
