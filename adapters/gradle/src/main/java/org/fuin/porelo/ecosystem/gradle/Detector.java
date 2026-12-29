package org.fuin.porelo.ecosystem.gradle;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.ProjectKind;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.HostUrl;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.PropertiesFile;
import org.fuin.porelo.ecosystem.shared.Tools;

/** Reads one checkout and the person's own Gradle files into one answer. */
final class Detector {
    private static final Pattern HEAP = Pattern.compile("-Xmx(\\d{1,15}[kKmMgG]?)\\b");
    private static final String JVM_ARGUMENTS = "org.gradle.jvmargs";

    private final Path root;
    private final Path home;
    private final List<Path> ownScripts;
    private final List<Script> own;
    private final FilePlaces places;

    /**
     * Reads for one checkout.
     *
     * @param root the checkout's real path
     * @param home the person's home
     * @throws IOException when the person's init scripts cannot be listed
     */
    Detector(Path root, Path home) throws IOException {
        this.root = root;
        this.home = home;
        this.ownScripts = ownScripts(home);
        this.own = scripts(home, ownScripts);
        this.places =
                new FilePlaces(
                        root,
                        home,
                        Stream.concat(
                                        Stream.of(home.resolve(GradleProperties.OWN)),
                                        ownScripts.stream())
                                .toArray(Path[]::new));
    }

    /** The answer. */
    Detection detect() throws IOException {
        BuildFiles files = new BuildFiles(root);
        GradleProperties properties = new GradleProperties(root, home, places);
        JavaNeeds java = new JavaNeeds(files, root, places);
        Hosts hosts = new Hosts();
        RepositoryBlocks repositories = new RepositoryBlocks(places, properties, hosts);
        OtherHosts others = new OtherHosts(places, properties, hosts);
        Stream.concat(files.scripts().stream(), own.stream())
                .forEach(
                        script -> {
                            repositories.read(script);
                            others.read(script);
                        });
        others.readNamedDocumentation(
                Stream.concat(files.scripts().stream(), own.stream()).toList());
        others.readWrapperJars(files.builds());
        others.readDefaultPortal(files);
        others.readToolchains(files, java.computed());
        java.daemon().ifPresent(others::readDaemon);

        Optional<Wrapper> wrapper = Wrapper.of(root);
        Place wrapperAt =
                wrapper.map(w -> places.of(root.resolve(Wrapper.FILE), w.line()))
                        .orElse(new Place("", 0, Origin.MACHINE));
        Optional<String> version = wrapper.flatMap(Wrapper::version);
        List<Finding> findings = new ArrayList<>(gradle(wrapper, version, wrapperAt));
        List<Finding> jdks = java.findings(new GradleJava(version), wrapperAt);
        findings.addAll(jdks);
        List<Tool> tools = new ArrayList<>();
        tools.add(gradleTool(wrapper, version, wrapperAt));
        tools.addAll(java.tools(jdks));
        findings.addAll(hosts.findings());
        findings.addAll(repositories.findings());
        memory().ifPresent(findings::add);
        ViewSigns.of(files, root, places).ifPresent(findings::add);

        List<Unplaced> unplaced = new ArrayList<>();
        unread(files).forEach(unplaced::add);
        for (BuildFiles.LeftOut one : files.leftOut()) {
            unplaced.add(
                    new Unplaced(
                            places.of(one.file(), one.line()).file(), one.line(), one.why(), true));
        }
        unplaced.addAll(repositories.unplaced());
        unplaced.addAll(others.unplaced());
        unplaced.addAll(PluginNeeds.of(files, root, places));
        return new Detection(
                new ProjectKind("java", "Java"),
                findings,
                tools,
                unplaced.stream().distinct().toList());
    }

    // A wrapper fetches its Gradle itself, so none has to be looked up for it.
    private static Tool gradleTool(Optional<Wrapper> wrapper, Optional<String> version, Place at) {
        return Tools.tool(
                ToolResolver.TOOL,
                "Gradle",
                version.orElse(""),
                wrapper.isPresent() ? "" : Tools.NOT_LOOKED_UP,
                version.flatMap(named -> Tools.ask(named, at)).stream().toList(),
                List.of());
    }

    // The wrapper's hosts stand beside the build's own, so they go alone once Gradle is laid in.
    private static List<Finding> gradle(
            Optional<Wrapper> wrapper, Optional<String> version, Place at) {
        List<Finding> all = new ArrayList<>();
        all.add(
                version.map(
                                named ->
                                        Answers.tool(
                                                ToolResolver.GRADLE,
                                                named,
                                                at,
                                                "the version the checkout's wrapper brings"))
                        .orElseGet(
                                () ->
                                        Answers.unknown(
                                                Finding.Part.TOOLS,
                                                ToolResolver.GRADLE,
                                                at,
                                                wrapper.isPresent()
                                                        ? "the wrapper's address names no version"
                                                        : "the checkout has no wrapper that names"
                                                                + " one")));
        wrapper.flatMap(w -> HostUrl.parse(w.url()))
                .ifPresent(
                        url ->
                                all.addAll(
                                        Hosts.reached(
                                                url.host(),
                                                at,
                                                "the wrapper downloads Gradle from it")));
        return all;
    }

    private Optional<Finding> memory() {
        Path file = root.resolve(GradleProperties.FILE);
        return PropertiesFile.read(file)
                .flatMap(
                        values ->
                                values.value(JVM_ARGUMENTS)
                                        .map(HEAP::matcher)
                                        .filter(Matcher::find)
                                        .map(
                                                heap ->
                                                        Answers.rule(
                                                                "memory.gradle",
                                                                heap.group(1),
                                                                places.of(
                                                                        file,
                                                                        values.line(JVM_ARGUMENTS)),
                                                                "the heap Gradle's daemon runs"
                                                                        + " with")));
    }

    private Stream<Unplaced> unread(BuildFiles files) {
        Stream<Path> properties =
                Stream.concat(
                                Stream.of(Wrapper.FILE, JavaNeeds.DAEMON, GradleProperties.FILE)
                                        .map(root::resolve),
                                Stream.of(home.resolve(GradleProperties.OWN)))
                        .filter(f -> Files.isRegularFile(f) && PropertiesFile.read(f).isEmpty());
        Stream<Path> scripts =
                Stream.concat(
                        files.unread().stream(),
                        ownScripts.stream()
                                .filter(f -> BoundedFile.unreadable(f, BoundedFile.BY_HAND)));
        return Stream.concat(scripts, properties)
                .map(
                        file ->
                                new Unplaced(
                                        places.of(file, 0).file(),
                                        0,
                                        "could not be read whole, so what it says is not in this"
                                                + " answer",
                                        true));
    }

    // The scripts Gradle runs before every build of this person's.
    private static List<Path> ownScripts(Path home) throws IOException {
        Path gradle = home.resolve(".gradle");
        List<Path> files = new ArrayList<>();
        files.add(gradle.resolve("init.gradle"));
        files.add(gradle.resolve("init.gradle.kts"));
        if (Files.isDirectory(gradle.resolve("init.d"))) {
            try (Stream<Path> each = Files.list(gradle.resolve("init.d"))) {
                each.filter(f -> f.toString().matches(".*\\.gradle(\\.kts)?"))
                        .sorted()
                        .forEach(files::add);
            }
        }
        return List.copyOf(files);
    }

    private static List<Script> scripts(Path home, List<Path> files) {
        return files.stream()
                .flatMap(
                        file ->
                                BoundedFile.text(file, BoundedFile.BY_HAND)
                                        .map(
                                                text ->
                                                        new Script(
                                                                home.resolve(".gradle"),
                                                                file,
                                                                text))
                                        .stream())
                .toList();
    }
}
