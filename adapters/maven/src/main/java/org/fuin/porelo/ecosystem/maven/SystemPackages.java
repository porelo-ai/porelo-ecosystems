package org.fuin.porelo.ecosystem.maven;

import static org.fuin.porelo.ecosystem.maven.PluginSettings.ANTRUN;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.EXEC;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.NATIVE;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.configurations;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.location;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.managedConfigurations;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.mergedConfigurations;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.settings;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.used;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.usedConfigurationsAbsent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
 * run, the programs exec-maven-plugin and maven-antrun-plugin run, and those of the checkout's
 * scripts they run; and what profiles left off would run.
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

    // The package of Porelo's default image, Ubuntu 24.04, that installs a program a plugin
    // runs, as Ubuntu's package contents for noble list its holder (python3 brings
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

    // Where the image's own programs lie; a program of the same name elsewhere is another.
    private static final Set<String> IMAGE_DIRECTORIES =
            Set.of("", "/bin/", "/sbin/", "/usr/bin/", "/usr/sbin/");

    private static final Set<String> ANT_TRUE = Set.of("true", "yes", "on");

    // Essential programs beside the shells and interpreters known that run a script or a program.
    private static final Set<String> RUN_WHAT_THEY_ARE_GIVEN =
            Set.of("awk", "nawk", "rbash", "env");

    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([^${}]+)}");

    private final ScriptPrograms scripts;
    private final MachineCondition machineCondition;
    private final LeftOut leftOut;
    private @Nullable Finding nativeBuild;
    private final Map<String, Finding> packages = new LinkedHashMap<>();

    SystemPackages(Path checkout, LeftOut leftOut) {
        this.machineCondition = new MachineCondition(checkout);
        this.scripts = new ScriptPrograms(checkout);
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
                        Answers.imagePackage(
                                name,
                                places.of(plugin.getLocation("")),
                                plugin.getArtifactId() + " runs it"));
            }
        }
        for (Xpp3Dom configuration : execConfigurations(model)) {
            Xpp3Dom executable = configuration.getChild("executable");
            if (executable != null && executable.getValue() != null) {
                Place place = places.of(location(executable));
                String written = executable.getValue().strip();
                List<String> arguments = arguments(configuration);
                @Nullable Path directory =
                        directory(model, text(configuration, "workingDirectory"));
                Run run = new Run("exec-maven-plugin", directory, output(model), place);
                if (!takeScript(run, written, arguments)) {
                    takeExecutable("exec-maven-plugin", written, place);
                    takeOtherScript(run, written, arguments);
                }
            }
        }
        for (Xpp3Dom configuration : configurations(model, ANTRUN)) {
            for (Xpp3Dom exec : execsOfAnt(configuration)) {
                String written =
                        Objects.requireNonNullElse(exec.getAttribute("executable"), "").strip();
                if (written.isEmpty() || written.startsWith("${java.home}")) {
                    continue; // nothing to run, or the JDK's own
                }
                List<String> arguments = argumentsOfAnt(exec);
                Place place = places.of(location(exec));
                if (written.contains("${") || written.contains("@{")) {
                    // Ant may set a property itself, and its tasks are not run.
                    notFilledIn("maven-antrun-plugin", written, place);
                    continue;
                }
                @Nullable Path directory = directory(model, exec.getAttribute("dir"));
                Run run = new Run("maven-antrun-plugin", directory, output(model), place);
                if (!takeScript(run, written, arguments)) {
                    if (!isMadeByBuild(run, exec, written)) {
                        takeExecutable("maven-antrun-plugin", written, place);
                    }
                    takeOtherScript(run, written, arguments);
                }
            }
        }
    }

    // A plugin that runs a program: where it runs, null where not known, where the module's build
    // writes, and where the
    // pom
    // says so.
    private record Run(String plugin, @Nullable Path directory, Path output, Place place) {}

    private static Path output(Model model) {
        Path module = Objects.requireNonNull(model.getProjectDirectory()).toPath();
        String written = model.getBuild() == null ? null : model.getBuild().getDirectory();
        return module.resolve(written == null ? "target" : written).normalize();
    }

    // Takes a script of the checkout that is run itself or given to a shell; false for a program.
    private boolean takeScript(Run run, String written, List<String> arguments) {
        if (written.isEmpty() || written.contains("${") || isMaven(written)) {
            return false;
        }
        String program = programName(written);
        if (ShellCommand.SHELLS.contains(program)) {
            takeShell(run, program, arguments);
            // Every image has sh and bash; another shell needs its package.
            return ShellPrograms.ESSENTIAL.contains(program);
        }
        Optional<Path> script =
                script(run, written)
                        .filter(file -> written.contains("/") || Files.isRegularFile(file));
        script.ifPresent(file -> takeScripts(run, file, false));
        return script.isPresent() || directoryNotKnown(run, written);
    }

    private void takeShell(Run run, String shell, List<String> arguments) {
        int text = ShellWords.script(arguments, 0);
        int given = ShellWords.file(arguments, 0);
        if (text >= 0) {
            String name = shell + " -c";
            take(run, name, scripts.ofText(arguments.get(text), name, run.directory()));
        } else if (given >= 0) {
            String written = arguments.get(given);
            if (written.contains("${")) {
                notFilledIn(run.plugin(), written, run.place());
            } else if (!directoryNotKnown(run, written)) {
                script(run, written).ifPresent(file -> takeScripts(run, file, true));
            }
        }
    }

    private Optional<Path> script(Run run, String written) {
        Path directory = run.directory();
        return directory != null || written.startsWith("/")
                ? scripts.inCheckout(written, directory == null ? Path.of("/") : directory)
                : Optional.empty();
    }

    // Names a script whose path starts in a directory outside the checkout, or not known.
    private boolean directoryNotKnown(Run run, String written) {
        boolean notKnown =
                run.directory() == null && !written.startsWith("/") && written.contains(".");
        if (notKnown) {
            leftOut.add(
                    run.place(),
                    run.plugin()
                            + " runs "
                            + written
                            + " in a directory that is not known or outside the checkout, and what"
                            + " it runs is not read");
        }
        return notKnown;
    }

    private void notFilledIn(String plugin, String written, Place place) {
        leftOut.add(
                place,
                plugin
                        + " runs "
                        + written
                        + ", which nothing read fills in, and what it runs is not read");
    }

    private void takeScripts(Run run, Path script, boolean byShell) {
        if (script.startsWith(run.output())) {
            return; // the build makes it, so the checkout says nothing of it
        }
        take(run, scripts.name(script), scripts.of(script, run.directory(), byShell));
    }

    // Takes in what a script and those it runs need; the first may have been read before.
    private void take(Run run, String script, List<ScriptPrograms.Script> read) {
        String plugin = run.plugin();
        Place place = run.place();
        String first = plugin + " runs " + script;
        for (ScriptPrograms.Script each : read) {
            String runs =
                    each.file().equals(script) ? first : first + ", and through it " + each.file();
            List<String> unknown = new ArrayList<>();
            for (ScriptPrograms.Program program : each.programs()) {
                String where = program.file() + ":" + program.line();
                String name = HOLDS.get(program.name());
                if (name == null) {
                    unknown.add(program.name() + " (" + where + ")");
                } else {
                    packages.putIfAbsent(
                            name,
                            Answers.imagePackage(
                                    name,
                                    place,
                                    runs
                                            + ", which runs "
                                            + program.name()
                                            + " at "
                                            + where
                                            + "; this package installs it"));
                }
            }
            if (!unknown.isEmpty()) {
                leftOut.add(
                        place,
                        runs
                                + ", which runs "
                                + String.join(", ", unknown)
                                + "; no package known here holds these, so the image must provide"
                                + " them, or project.yml names their packages");
            }
            for (ScriptPrograms.Unread unread : each.unread()) {
                String note = plugin + " runs " + unread.what();
                if (unread.failure()) {
                    leftOut.failed(place, note);
                } else {
                    leftOut.add(place, note);
                }
            }
        }
    }

    // A script of another language given to the program that reads it is named, never read.
    private boolean takeOtherScript(Run run, String written, List<String> arguments) {
        int given = ShellWords.fileOfInterpreter(arguments, 0);
        String program = programName(written);
        if (given < 0 || !ScriptPrograms.INTERPRETERS.contains(program)) {
            return false;
        }
        String argument = arguments.get(given);
        if (argument.contains("${")) {
            notFilledIn(run.plugin(), argument, run.place());
            return true;
        }
        if (directoryNotKnown(run, argument)) {
            return true;
        }
        Optional<Path> script =
                script(run, argument).filter(file -> !file.startsWith(run.output()));
        script.ifPresent(
                file -> {
                    String runs = run.plugin() + " runs " + scripts.name(file);
                    if (Files.isRegularFile(file)) {
                        leftOut.add(
                                run.place(),
                                runs
                                        + ", a script for "
                                        + program
                                        + ", and what it runs is not read");
                    } else {
                        leftOut.failed(run.place(), runs + ", which is missing");
                    }
                });
        return script.isPresent();
    }

    // Where a plugin runs a program: the directory written, else the module's; null for one outside
    // the checkout or not filled in.
    private @Nullable Path directory(Model model, @Nullable String written) {
        Path module = Objects.requireNonNull(model.getProjectDirectory()).toPath();
        if (written == null || written.isBlank()) {
            return module;
        }
        return written.contains("${")
                ? null
                : scripts.inCheckout(written.strip(), module).orElse(null);
    }

    private static @Nullable String text(Xpp3Dom configuration, String name) {
        Xpp3Dom child = configuration.getChild(name);
        return child == null ? null : child.getValue();
    }

    // Those of exec-maven-plugin's executions, and after them what its management gives.
    private static List<Xpp3Dom> execConfigurations(Model model) {
        List<Xpp3Dom> all = new ArrayList<>(mergedConfigurations(model, EXEC));
        if (!usedConfigurationsAbsent(model, EXEC)) {
            all.addAll(managedConfigurations(model, EXEC));
        }
        return all;
    }

    private static List<String> arguments(Xpp3Dom configuration) {
        String line = text(configuration, "commandlineArgs");
        if (line != null && !line.isBlank()) {
            return words(line);
        }
        Xpp3Dom arguments = configuration.getChild("arguments");
        return arguments == null
                ? List.of()
                : Arrays.stream(arguments.getChildren())
                        .map(Xpp3Dom::getValue)
                        .filter(Objects::nonNull)
                        .map(String::strip)
                        .toList();
    }

    private static List<String> argumentsOfAnt(Xpp3Dom exec) {
        List<String> arguments = new ArrayList<>();
        for (Xpp3Dom arg : exec.getChildren("arg")) {
            for (String name : List.of("value", "file", "path")) {
                if (arg.getAttribute(name) != null) {
                    arguments.add(arg.getAttribute(name));
                }
            }
            if (arg.getAttribute("line") != null) {
                arguments.addAll(words(arg.getAttribute("line")));
            }
        }
        return arguments;
    }

    private static List<String> words(String line) {
        return new ShellLexer(line.strip(), 0, ShellCommand.Shell.POSIX, 0, 0)
                .commands().stream().flatMap(command -> command.words().stream()).toList();
    }

    // Ant looks for such a program in the task's directory before the system's, so one not known
    // here is taken for the build's own.
    private static boolean isMadeByBuild(Run run, Xpp3Dom exec, String written) {
        @Nullable Path directory = run.directory();
        String resolve = Objects.requireNonNullElse(exec.getAttribute("resolveexecutable"), "");
        return ANT_TRUE.contains(resolve.toLowerCase(Locale.ROOT))
                && !written.contains("/")
                && !HOLDS.containsKey(written)
                && directory != null
                && directory.startsWith(run.output());
    }

    // The exec tasks of an Ant target, however deep, but for those of another system.
    private static List<Xpp3Dom> execsOfAnt(Xpp3Dom configuration) {
        List<Xpp3Dom> execs = new ArrayList<>();
        Deque<Xpp3Dom> open = new ArrayDeque<>(List.of(configuration));
        while (!open.isEmpty()) {
            Xpp3Dom element = open.pop();
            String family = element.getAttribute("osfamily");
            String systems = element.getAttribute("os");
            if (element.getName().equals("exec")
                    && (systems == null || systems.contains("Linux"))
                    && (family == null || family.toLowerCase(Locale.ROOT).equals("unix"))) {
                execs.add(element);
            }
            List<Xpp3Dom> children = Arrays.asList(element.getChildren());
            for (int k = children.size() - 1; k >= 0; k--) {
                open.push(children.get(k));
            }
        }
        return execs;
    }

    private static boolean isMaven(String written) {
        return ShellCommand.MAVEN.contains(programName(written));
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

    private void takeExecutable(String plugin, String written, Place place) {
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
                            plugin + " runs this, which nothing read fills in"));
            return;
        }
        // A JDK's or Maven's is named already.
        if (isInImage(written, ShellPrograms.JDK_AND_MAVEN)
                || isMaven(written)
                || isInImage(written, ShellPrograms.ESSENTIAL)) {
            return;
        }
        String program = programName(written);
        String name = HOLDS.get(program);
        if (name == null) {
            leftOut.failed(
                    place,
                    plugin
                            + " runs "
                            + program
                            + ", which no package known here holds; the image must provide it, or"
                            + " project.yml names its package");
            return;
        }
        packages.putIfAbsent(
                name,
                Answers.imagePackage(
                        name,
                        place,
                        plugin + " runs " + program + ", which this package installs"));
    }

    private static String programName(String written) {
        return written.substring(written.lastIndexOf('/') + 1);
    }

    private static boolean isInImage(String written, Set<String> programs) {
        String program = programName(written);
        String directory = written.substring(0, written.length() - program.length());
        return IMAGE_DIRECTORIES.contains(directory) && programs.contains(program);
    }

    // A program the image has may itself run what it is given, which may need more.
    private static boolean mayRunAnother(String written) {
        String program = programName(written);
        return ShellCommand.SHELLS.contains(program)
                || ScriptPrograms.INTERPRETERS.contains(program)
                || RUN_WHAT_THEY_ARE_GIVEN.contains(program);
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
                    || written.equals("mvn")
                    || (isInImage(written, ShellPrograms.ESSENTIAL) && !mayRunAnother(written))) {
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
