package org.fuin.porelo.ecosystem.maven;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.maven.model.BuildBase;
import org.apache.maven.model.Extension;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.Model;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginManagement;
import org.apache.maven.model.Profile;
import org.apache.maven.model.building.ModelBuildingException;
import org.apache.maven.model.building.ModelBuildingResult;
import org.apache.maven.model.building.ModelProblem;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.OwnFile;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.UnknownValue;
import org.fuin.porelo.ecosystem.shared.Unplaced;
import org.jspecify.annotations.Nullable;

/**
 * Answers which repository hosts a checkout's build must reach, reading files and running nothing.
 */
public final class RepositoryHosts {
    private static final String EXTENSIONS = ".mvn/extensions.xml";
    private static final String EXTENSION_LOADED =
            "this loads a Maven extension, whose code can change the model; it is not loaded, so"
                    + " what it changes is not in this answer"
                    + OwnFile.HOST_OR_TOOL;

    private final Places places;
    private final UserSettings settings;
    private final ModelReader reader;
    private final Path settingsFile;
    private final Set<RepositoryHost> hosts = new LinkedHashSet<>();
    private final Set<UnknownValue> unknowns = new LinkedHashSet<>();
    // The first pom or parent that went unread: what it would say is not known.
    private @Nullable UnknownValue firstUnread;
    private final Set<Unplaced> unplaced = new LinkedHashSet<>();
    private final ModelLoader loader;
    private final HostCollector collector;
    private final MavenOptions options;
    private final MachineCondition machineCondition;

    private RepositoryHosts(
            Places places,
            Path settingsFile,
            UserSettings settings,
            List<Path> roots,
            MavenOptions options,
            ModelReader reader) {
        this.places = places;
        this.reader = reader;
        this.settings = settings;
        this.settingsFile = settingsFile;
        this.options = options;
        this.machineCondition = new MachineCondition(places.checkout());
        this.collector = new HostCollector(places, settings, options, hosts, unknowns, unplaced);
        this.loader =
                new ModelLoader(
                        places, settings, options, roots, machineCondition, this::parentUnread);
    }

    /**
     * Reads a checkout with the settings in the person's home.
     *
     * @param checkout the directory holding the root {@code pom.xml}
     * @param home the home whose {@code .m2} holds the person's settings and local repository
     * @return the answer; what cannot be answered is named in it
     * @throws IOException when the person's settings cannot be read
     * @throws NotAMavenCheckoutException when the checkout holds no {@code pom.xml}
     */
    public static RepositoryHostsAnswer read(Path checkout, Path home) throws IOException {
        return read(checkout, home, (model, parentsLeftOff, places) -> {});
    }

    /** Reads a checkout, handing each pom's effective model to what else needs it. */
    static RepositoryHostsAnswer read(Path checkout, Path home, ModelReader reader)
            throws IOException {
        SettingsFiles files = SettingsFiles.of(checkout, home);
        Places places = files.places();
        MavenOptions options = files.options();
        Path globalFile = files.global();
        UserSettings global =
                globalFile == null
                        ? UserSettings.NONE
                        : SettingsReader.read(globalFile, options, places);
        UserSettings settings = SettingsReader.read(files.settings(), options, places).over(global);
        String localRepository = options.property("maven.repo.local");
        List<Path> roots =
                ModelLoader.localRoots(
                        localRepository != null ? localRepository : settings.localRepository(),
                        files.home());
        return new RepositoryHosts(places, files.settings(), settings, roots, options, reader)
                .answer(globalFile);
    }

    private RepositoryHostsAnswer answer(@Nullable Path globalFile) {
        Path checkout = places.checkout();
        Path rootPom = checkout.resolve("pom.xml");
        if (!Files.isRegularFile(rootPom)) {
            throw new NotAMavenCheckoutException(checkout.toString());
        }
        unplaced.addAll(options.notes());
        if (options.settings() != null && !Files.isRegularFile(settingsFile)) {
            failed(
                    new UnknownValue(
                            options.settings(),
                            "these settings are named for the build and are not there, and Maven"
                                    + " stops on that",
                            options.settingsPlace()));
        }
        if (options.globalSettings() != null
                && (globalFile == null || !Files.isRegularFile(globalFile))) {
            failed(
                    new UnknownValue(
                            options.globalSettings(),
                            "these global settings are named for the build and are not there, and"
                                    + " Maven stops on that",
                            options.globalSettingsPlace()));
        }
        settings.proxies().forEach(collector::answerProxy);
        if (WrapperProperties.unreadable(checkout)) {
            unplaced.add(
                    Unplaced.failure(
                            "this file is too large or cannot be read, so the Maven the wrapper"
                                    + " fetches and the host it fetches it from are not in this"
                                    + " answer"
                                    + OwnFile.HOST_OR_TOOL,
                            new Place(WrapperProperties.FILE, 0, Origin.CHECKOUT)));
        }
        if (Files.exists(checkout.resolve(EXTENSIONS))) {
            unplaced.add(
                    Unplaced.remark(
                            "this file loads Maven extensions, which can change the model; they are"
                                    + " not loaded, so what they change is not in this answer"
                                    + OwnFile.HOST_OR_TOOL,
                            new Place(EXTENSIONS, 0, Origin.CHECKOUT)));
        }
        settings.unread()
                .forEach(
                        value -> {
                            UnknownValue one =
                                    new UnknownValue(value.what(), value.why(), value.place());
                            if (value.stops()) {
                                failed(one);
                            } else {
                                unknowns.add(one);
                            }
                        });
        Set<String> decided = new HashSet<>();
        loader.decidedProfiles().forEach(profile -> decided.add(profile.getId()));
        settings.unknowns().stream()
                .filter(condition -> !decided.contains(condition.profile()))
                .forEach(
                        condition ->
                                unknowns.add(
                                        new UnknownValue(
                                                "profile " + condition.profile(),
                                                "active only under a condition on "
                                                        + condition.condition()
                                                        + ", which depends on where the build runs",
                                                condition.place())));
        Deque<Path> poms = new ArrayDeque<>(List.of(rootPom));
        Set<Path> seen = new HashSet<>();
        while (!poms.isEmpty()) {
            Path pom = poms.pop();
            // By the real path: links in a checkout can name one pom by endless paths.
            if (seen.add(Places.realOrNormal(pom))) {
                poms.addAll(readPom(pom));
            }
        }
        return new RepositoryHostsAnswer(
                List.copyOf(hosts), List.copyOf(unknowns), List.copyOf(unplaced), firstUnread);
    }

    // In the effective model, so a plugin managed elsewhere counts only once a build uses it.
    private void answerExtensions(Model model, ModelBuildingResult result) {
        if (model.getBuild() != null) {
            model.getBuild().getExtensions().forEach(this::nameExtension);
            PluginManagement managed = model.getBuild().getPluginManagement();
            model.getBuild()
                    .getPlugins()
                    .forEach(
                            plugin -> {
                                answerPlugin(plugin, managed);
                                collector.answerWhatItReaches(plugin, managed);
                            });
        }
        result.getModelIds().stream()
                .map(result::getRawModel)
                .filter(Objects::nonNull)
                .flatMap(raw -> raw.getProfiles().stream())
                .filter(profile -> machineCondition.of(profile.getActivation()) != null)
                .map(Profile::getBuild)
                .filter(Objects::nonNull)
                .map(BuildBase::getPlugins)
                .forEach(plugins -> plugins.forEach(plugin -> answerPlugin(plugin, null)));
    }

    private void nameExtension(Extension extension) {
        unplaced.add(Unplaced.remark(EXTENSION_LOADED, places.of(extension.getLocation(""))));
    }

    private void answerPlugin(Plugin plugin, @Nullable PluginManagement managed) {
        Plugin stated = plugin;
        if (plugin.getExtensions() == null && managed != null) {
            stated =
                    managed.getPlugins().stream()
                            .filter(other -> other.getKey().equals(plugin.getKey()))
                            .findFirst()
                            .orElse(plugin);
        }
        String extensions = stated.getExtensions();
        if (extensions != null && !extensions.equals("false")) {
            InputLocation at = stated.getLocation("extensions");
            unplaced.add(
                    Unplaced.remark(
                            EXTENSION_LOADED, places.of(at != null ? at : stated.getLocation(""))));
        }
    }

    private List<Path> readPom(Path pom) {
        if (!Files.isRegularFile(pom)) {
            unread(
                    new UnknownValue(
                            pom.getFileName().toString(),
                            "this is no regular file, and is not read",
                            places.of(pom, 0)));
            return List.of();
        }
        try {
            ModelBuildingResult result = loader.build(pom);
            takeRefusals();
            answerModel(result, pom);
            reader.read(result.getEffectiveModel(), parentsLeftOff(result), places);
            return modulesOf(result.getEffectiveModel(), pom);
        } catch (ModelBuildingException e) {
            answerFailure(e, pom);
            return List.of();
        } catch (OutOfMemoryError | StackOverflowError e) {
            return refused(pom, "filling in its properties grew beyond what can be held");
        } catch (Error e) {
            // A native image holds no part of the model it was not told of, and says so this way.
            return refused(pom, "it reaches a part of Maven's model this executable does not hold");
        } catch (RuntimeException e) {
            // The builder gives up on a broken pom in ways of its own, and one pom must not end
            // the answer for the rest. Its message is not repeated: it can name anything.
            return refused(pom, "Maven's model builder stops on it");
        }
    }

    // The effective model holds the pom's own profiles only, so a parent's come from its raw model.
    private static List<Profile> parentsLeftOff(ModelBuildingResult result) {
        List<Profile> leftOff = new ArrayList<>();
        for (String parent : result.getModelIds().stream().skip(1).toList()) {
            Model raw = result.getRawModel(parent);
            if (raw == null) {
                continue;
            }
            Set<String> active =
                    result.getActivePomProfiles(parent).stream()
                            .map(Profile::getId)
                            .collect(Collectors.toSet());
            raw.getProfiles().stream()
                    .filter(profile -> !active.contains(profile.getId()))
                    .forEach(leftOff::add);
        }
        return leftOff;
    }

    private List<Path> refused(Path pom, String why) {
        Place place = places.of(pom, 0);
        unread(new UnknownValue(place.file(), "refused: " + why, place));
        return List.of();
    }

    private void unread(UnknownValue what) {
        if (firstUnread == null) {
            firstUnread = what;
        }
        failed(what);
    }

    // What names the file it stands in needs no second name for it.
    private void failed(UnknownValue what) {
        String note =
                what.what().equals(what.place().file())
                        ? what.why()
                        : what.what() + ": " + what.why();
        unplaced.add(Unplaced.failure(note, what.place()));
    }

    private void parentUnread(UnknownValue parent) {
        unread(parent);
    }

    private void answerFailure(ModelBuildingException failure, Path pom) {
        Place place = places.of(pom, 0);
        List<UnknownValue> refusals = loader.takeRefusals();
        if (!refusals.isEmpty()) {
            // The pom the guard refused, often a parent, is the one that went unread.
            refusals.forEach(this::unread);
            return;
        }
        if (firstUnread == null) {
            firstUnread = new UnknownValue(place.file(), "Maven's model builder refuses it", place);
        }
        for (ModelProblem problem : failure.getProblems()) {
            if (problem.getSeverity() != ModelProblem.Severity.WARNING) {
                failed(
                        new UnknownValue(
                                places.of(pom, 0).file(),
                                "Maven's model builder refuses this pom: "
                                        + places.withoutThePaths(problem.getMessage()),
                                places.of(
                                        problem.getSource(),
                                        Math.max(problem.getLineNumber(), 0))));
            }
        }
    }

    private void takeRefusals() {
        loader.takeRefusals().forEach(this::failed);
    }

    private void answerModel(ModelBuildingResult result, Path pom) {
        Model model = result.getEffectiveModel();
        answerProblems(result, pom);
        answerExtensions(model, result);
        model.getRepositories()
                .forEach(r -> collector.answerRepository(r, RepositoryHost.Kind.REPOSITORY, model));
        model.getPluginRepositories()
                .forEach(
                        r ->
                                collector.answerRepository(
                                        r, RepositoryHost.Kind.PLUGIN_REPOSITORY, model));
        result.getModelIds().forEach(id -> answerConditionalProfiles(result, id));
    }

    // The first phase goes on after an error, and leaves the value it could not fill in empty.
    private void answerProblems(ModelBuildingResult result, Path pom) {
        for (ModelProblem problem : result.getProblems()) {
            if (problem.getSeverity() != ModelProblem.Severity.WARNING) {
                unknowns.add(
                        new UnknownValue(
                                places.of(pom, 0).file(),
                                "Maven's model builder found a problem in this pom: "
                                        + places.withoutThePaths(problem.getMessage()),
                                places.of(
                                        problem.getSource(),
                                        Math.max(problem.getLineNumber(), 0))));
            }
        }
    }

    private void answerConditionalProfiles(ModelBuildingResult result, String modelId) {
        Model raw = result.getRawModel(modelId);
        if (raw == null) {
            return;
        }
        for (Profile profile : raw.getProfiles()) {
            String condition = machineCondition.of(profile.getActivation());
            if (condition != null && holdsSomething(profile)) {
                InputLocation id = profile.getLocation("id");
                Place place = places.of(id != null ? id : profile.getLocation(""));
                unknowns.add(
                        new UnknownValue(
                                "profile " + profile.getId(),
                                "active only under a condition on "
                                        + condition
                                        + ", which depends on where the build runs; what it holds"
                                        + " is not answered",
                                place));
            }
        }
    }

    private static boolean holdsSomething(Profile profile) {
        return !profile.getRepositories().isEmpty()
                || !profile.getPluginRepositories().isEmpty()
                || !profile.getProperties().isEmpty()
                || !profile.getModules().isEmpty();
    }

    private List<Path> modulesOf(Model model, Path pom) {
        List<Path> modules = new ArrayList<>();
        Path directory = pom.toAbsolutePath().normalize().resolveSibling("");
        InputLocation lines = model.getLocation("modules");
        for (int i = 0; i < model.getModules().size(); i++) {
            String module = model.getModules().get(i);
            Path target = directory.resolve(module.replace('\\', File.separatorChar)).normalize();
            Path modulePom = Files.isDirectory(target) ? target.resolve("pom.xml") : target;
            if (Files.isRegularFile(modulePom)) {
                modules.add(modulePom);
            } else {
                unread(
                        new UnknownValue(
                                "module " + places.withoutThePaths(module),
                                "it is missing, and is not read",
                                placeOfModule(lines, i, pom)));
            }
        }
        return modules;
    }

    private Place placeOfModule(@Nullable InputLocation lines, int index, Path pom) {
        InputLocation line = lines == null ? null : lines.getLocation(index);
        return line == null ? places.of(pom, 0) : places.of(line);
    }
}
