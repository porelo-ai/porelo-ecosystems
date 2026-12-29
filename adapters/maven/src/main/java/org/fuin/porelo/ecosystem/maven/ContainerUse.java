package org.fuin.porelo.ecosystem.maven;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Model;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.building.DefaultModelBuildingRequest;
import org.apache.maven.model.building.ModelBuildingRequest;
import org.apache.maven.model.management.DefaultPluginManagementInjector;
import org.apache.maven.model.plugin.DefaultPluginConfigurationExpander;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Unplaced;

/** What in a build starts containers, and the images it starts them from. */
final class ContainerUse {
    private static final String TESTCONTAINERS = "org.testcontainers";
    private static final String DOCKER = "io.fabric8:docker-maven-plugin";
    private static final Set<String> PLUGINS =
            Set.of(
                    DOCKER,
                    "com.spotify:dockerfile-maven-plugin",
                    "org.eclipse.jkube:kubernetes-maven-plugin",
                    "org.eclipse.jkube:openshift-maven-plugin",
                    "io.fabric8:fabric8-maven-plugin");
    // Neither a property left open nor a placeholder the plugin fills in, such as %v.
    private static final Pattern IMAGE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._/:@-]*");
    private static final int MOST_SOURCES = 5000;
    private static final String NONE_FOUND =
            "Testcontainers starts containers, and no image of one was found in the module's test"
                    + " sources";

    private final List<Unplaced> unplaced = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();
    private final Set<Finding> findings = new LinkedHashSet<>();
    // The docker-maven-plugin with no image starts nothing, as in a parent whose modules name them.
    private final Set<Finding> withoutImage = new LinkedHashSet<>();
    private boolean dockerNamed;
    // Dependencies of modules without a test source, though a module sharing one may have some.
    private final Map<Place, String> open = new LinkedHashMap<>();
    private final Set<Place> answered = new HashSet<>();

    private final BuildModules modules = new BuildModules();
    // Those whose own pom does not name Testcontainers.
    private final Map<Model, Places> others = new LinkedHashMap<>();

    /** Takes in one pom's effective model, whose inherited parts stand in their own pom. */
    void read(Model model, Places places) {
        List<Place> dependencies = new ArrayList<>();
        for (Dependency dependency : model.getDependencies()) {
            if (TESTCONTAINERS.equals(dependency.getGroupId())
                    && !"pom".equals(dependency.getType())) {
                Place place = places.of(dependency.getLocation(""));
                dependencies.add(place);
                add(place, "this build uses Testcontainers, whose tests start containers");
            }
        }
        modules.add(model);
        if (dependencies.isEmpty()) {
            others.put(model, places);
        } else {
            readOwn(model, ownFirst(model, dependencies, places), places);
        }
        for (Plugin plugin : PluginSettings.used(model)) {
            if (plugin.getKey().equals(DOCKER)) {
                readDocker(
                        model, asItRuns(model, plugin), places.of(plugin.getLocation("")), places);
            } else if (PLUGINS.contains(plugin.getKey())) {
                Place place = places.of(plugin.getLocation(""));
                add(place, starts(plugin));
                findings.add(unknown(place, starts(plugin) + "; the images it needs are not read"));
            }
        }
    }

    /** Reads the modules another one brings Testcontainers into, once every pom is taken in. */
    void readBroughtIn() {
        others.forEach(
                (model, places) -> {
                    List<Place> by =
                            modules.bringing(model, TESTCONTAINERS).stream()
                                    .map(dependency -> places.of(dependency.getLocation("")))
                                    .toList();
                    if (!by.isEmpty()) {
                        readBroughtIn(model, by, places);
                    }
                });
    }

    private void readBroughtIn(Model model, List<Place> by, Places places) {
        Sources read = readSources(model, places);
        if (read.mayStart() && !read.named()) {
            // At this module, since a parent's line would not say which one it is.
            Place pom =
                    model.getPomFile() == null
                            ? by.get(0)
                            : places.of(model.getPomFile().toPath(), 0);
            Place place = ownFirst(model, by, places);
            findings.add(unknown(place.file().equals(pom.file()) ? place : pom, NONE_FOUND));
        }
    }

    private void readOwn(Model model, Place dependency, Places places) {
        Sources read = readSources(model, places);
        if (read.named()) {
            answered.add(dependency);
        } else if (read.any()) {
            findings.add(unknown(dependency, NONE_FOUND));
        } else {
            open.put(dependency, NONE_FOUND);
        }
    }

    private void readDocker(Model model, Plugin plugin, Place place, Places places) {
        if (isSkipped(model, plugin)) {
            return;
        }
        add(place, starts(plugin));
        if (readImages(model, plugin, places)) {
            dockerNamed = true;
        } else {
            withoutImage.add(
                    unknown(place, starts(plugin) + ", and its configuration names no image"));
        }
    }

    private static String starts(Plugin plugin) {
        return plugin.getArtifactId() + " starts containers or needs their daemon";
    }

    /** What was seen, once for each place it stands. */
    List<Unplaced> unplaced() {
        return List.copyOf(unplaced);
    }

    /** Each image at each place it is named, and each place whose image cannot be read. */
    List<Finding> findings() {
        List<Finding> all = new ArrayList<>(findings);
        if (!dockerNamed) {
            all.addAll(withoutImage);
        }
        open.forEach(
                (place, why) -> {
                    if (!answered.contains(place)) {
                        all.add(unknown(place, why));
                    }
                });
        return all;
    }

    // A dependency of the module's own says more than one its parent hands to every module.
    private static Place ownFirst(Model model, List<Place> dependencies, Places places) {
        if (model.getPomFile() != null) {
            String pom = places.of(model.getPomFile().toPath(), 0).file();
            for (Place dependency : dependencies) {
                if (dependency.file().equals(pom)) {
                    return dependency;
                }
            }
        }
        return dependencies.get(0);
    }

    // Whether there are any, one may start a container, and one names a place to start from.
    private record Sources(boolean any, boolean mayStart, boolean named) {}

    private Sources readSources(Model model, Places places) {
        List<Path> sources = sources(model, places);
        boolean mayStart = false;
        boolean named = false;
        for (Path source : sources) {
            Optional<String> text = BoundedFile.text(source, BoundedFile.BY_HAND);
            if (text.isEmpty()) {
                notRead(
                        places.of(source, 0),
                        "this source is too large or cannot be read, so the container images it"
                                + " names are not in this answer");
                continue;
            }
            TestcontainersImages.Source read = TestcontainersImages.of(text.get());
            mayStart |= read.mayStart();
            for (TestcontainersImages.Image image : read.images()) {
                named = true;
                Place place = places.of(source, image.line());
                findings.add(
                        image.unknown()
                                ? unknown(
                                        place,
                                        "Testcontainers starts a container here, and its image is"
                                                + " no text or constant of this file")
                                : image(place, image.name(), "Testcontainers starts it"));
            }
        }
        return new Sources(!sources.isEmpty(), mayStart, named);
    }

    private List<Path> sources(Model model, Places places) {
        List<Path> sources = new ArrayList<>();
        if (model.getProjectDirectory() == null
                || model.getBuild() == null
                || model.getBuild().getTestSourceDirectory() == null) {
            return sources;
        }
        // The model as it is built here still holds the folder as the pom writes it.
        Path folder =
                model.getProjectDirectory()
                        .toPath()
                        .resolve(model.getBuild().getTestSourceDirectory());
        try {
            Files.walkFileTree(
                    folder,
                    new SimpleFileVisitor<>() {
                        @Override
                        public FileVisitResult visitFile(Path file, BasicFileAttributes at) {
                            if (!file.toString().endsWith(".java") || !at.isRegularFile()) {
                                return FileVisitResult.CONTINUE;
                            }
                            if (sources.size() == MOST_SOURCES) {
                                notRead(
                                        places.of(folder, 0),
                                        "this folder holds more than "
                                                + MOST_SOURCES
                                                + " sources; the container images the others name"
                                                + " are not in this answer");
                                return FileVisitResult.TERMINATE;
                            }
                            sources.add(file);
                            return FileVisitResult.CONTINUE;
                        }

                        @Override
                        public FileVisitResult visitFileFailed(Path file, IOException e) {
                            return FileVisitResult.CONTINUE;
                        }
                    });
        } catch (IOException e) {
            notRead(
                    places.of(folder, 0),
                    "this folder cannot be read whole, so the container images its sources name"
                            + " may be missing in this answer");
        }
        return sources;
    }

    // Whether the configuration names any image, one the plugin builds itself included.
    private boolean readImages(Model model, Plugin plugin, Places places) {
        List<Xpp3Dom> images =
                PluginSettings.settings(plugin).flatMap(ContainerUse::images).toList();
        boolean elsewhere = pullsFromAnother(model, plugin);
        for (Xpp3Dom image : images) {
            if (image.getChild("build") != null) {
                continue;
            }
            Xpp3Dom name = image.getChild("name");
            String written = name == null || name.getValue() == null ? "" : name.getValue().strip();
            Place place = places.of(PluginSettings.location(name == null ? image : name));
            boolean readable =
                    IMAGE.matcher(written).matches()
                            && !elsewhere
                            && image.getChild("registry") == null
                            && image.getChild("external") == null;
            findings.add(
                    readable
                            ? image(place, written, "docker-maven-plugin starts it")
                            : unknown(
                                    place,
                                    "docker-maven-plugin starts a container here, and its image is"
                                            + " not spelled out"));
        }
        return !images.isEmpty();
    }

    // The model as it is built here holds a plugin as the pom writes it: Maven's own steps lay it
    // over what the management sets, and each execution over the plugin.
    private static Plugin asItRuns(Model model, Plugin plugin) {
        Model merged = model.clone();
        ModelBuildingRequest request = new DefaultModelBuildingRequest();
        new DefaultPluginManagementInjector().injectManagement(merged, request, problem -> {});
        new DefaultPluginConfigurationExpander()
                .expandPluginConfiguration(merged, request, problem -> {});
        return PluginSettings.used(merged).stream()
                .filter(p -> p.getKey().equals(plugin.getKey()))
                .findFirst()
                .orElse(plugin);
    }

    private static Stream<Xpp3Dom> images(Xpp3Dom configuration) {
        Xpp3Dom images = configuration.getChild("images");
        return images == null ? Stream.empty() : Stream.of(images.getChildren("image"));
    }

    // Its registry becomes part of the name, by rules of the plugin's own.
    private static boolean pullsFromAnother(Model model, Plugin plugin) {
        return Stream.of("docker.registry", "docker.pull.registry")
                        .anyMatch(model.getProperties()::containsKey)
                || PluginSettings.settings(plugin)
                        .anyMatch(
                                c ->
                                        c.getChild("registry") != null
                                                || c.getChild("pullRegistry") != null);
    }

    private static boolean isSkipped(Model model, Plugin plugin) {
        Xpp3Dom skip =
                plugin.getConfiguration() instanceof Xpp3Dom dom ? dom.getChild("skip") : null;
        return "true"
                .equals(
                        skip != null
                                ? skip.getValue()
                                : model.getProperties().getProperty("docker.skip"));
    }

    private static Finding image(Place place, String image, String note) {
        return Answers.tool("container." + image, image, place, note);
    }

    private static Finding unknown(Place place, String why) {
        return Answers.unknown(Finding.Part.TOOLS, "container", place, why);
    }

    // One line per pom and statement, however many artifacts or lines stand there.
    private void add(Place place, String note) {
        add(Unplaced.remark(note, place));
    }

    private void notRead(Place place, String note) {
        add(Unplaced.failure(note, place));
    }

    private void add(Unplaced one) {
        if (seen.add(one.place().file() + "\n" + one.note())) {
            unplaced.add(one);
        }
    }
}
