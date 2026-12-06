package org.fuin.porelo.ecosystem.maven;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.apache.maven.model.Profile;
import org.apache.maven.model.building.DefaultModelBuilder;
import org.apache.maven.model.building.DefaultModelBuilderFactory;
import org.apache.maven.model.building.DefaultModelBuildingRequest;
import org.apache.maven.model.building.FileModelSource;
import org.apache.maven.model.building.ModelBuildingException;
import org.apache.maven.model.building.ModelBuildingRequest;
import org.apache.maven.model.building.ModelBuildingResult;
import org.apache.maven.model.building.ModelProcessor;
import org.apache.maven.model.interpolation.ModelInterpolator;
import org.apache.maven.model.interpolation.StringVisitorModelInterpolator;
import org.apache.maven.model.profile.activation.FileProfileActivator;
import org.apache.maven.model.profile.activation.ProfileActivator;
import org.apache.maven.model.profile.activation.PropertyProfileActivator;
import org.apache.maven.model.root.RootLocator;
import org.fuin.porelo.ecosystem.shared.UnknownValue;
import org.jspecify.annotations.Nullable;

/**
 * Builds one pom's effective model as the build would see it, from the checkout and the local
 * repository only: with the settings' profiles in their files' order, the properties given to
 * Maven, and every pom read through the guard.
 */
final class ModelLoader {
    private final Places places;
    private final UserSettings settings;
    private final MavenOptions options;
    private final List<Path> localRoots;
    private final MachineCondition machineCondition;
    private final Consumer<UnknownValue> parentUnread;
    private final PomGuard guard;
    private final DefaultModelBuilder builder;

    /**
     * @param parentUnread told of each parent the local repository does not hold
     */
    ModelLoader(
            Places places,
            UserSettings settings,
            MavenOptions options,
            List<Path> localRoots,
            MachineCondition machineCondition,
            Consumer<UnknownValue> parentUnread) {
        this.places = places;
        this.settings = settings;
        this.options = options;
        this.localRoots = localRoots;
        this.machineCondition = machineCondition;
        this.parentUnread = parentUnread;
        var factory = new GuardedFactory(places, machineCondition);
        this.builder = factory.newInstance();
        this.guard = factory.guard();
    }

    ModelBuildingResult build(Path pom) throws ModelBuildingException {
        return builder.build(request(pom));
    }

    /** What the guard refused since the last ask. */
    List<UnknownValue> takeRefusals() {
        return guard.takeRefusals();
    }

    // A settings profile whose conditions only the checkout decides: Maven's selector decides it.
    List<Profile> decidedProfiles() {
        // -P names a settings profile too, and turns it on whatever its conditions say.
        return settings.idleProfiles().stream()
                .filter(
                        profile ->
                                options.activeProfiles().contains(profile.getId())
                                        || profile.getActivation() != null
                                                && machineCondition.of(profile.getActivation())
                                                        == null)
                .toList();
    }

    private ModelBuildingRequest request(Path pom) {
        var request = new DefaultModelBuildingRequest();
        // Below this level the builder takes no property given to Maven.
        request.setValidationLevel(ModelBuildingRequest.VALIDATION_LEVEL_MAVEN_2_0);
        request.setProcessPlugins(false);
        // The first phase ends before imports, which bring no repository and no property.
        request.setTwoPhaseBuilding(true);
        request.setLocationTracking(true);
        // Only what the checkout gives the build: the rest of the machine is for where it runs.
        Properties system = new Properties();
        system.putAll(options.system());
        // Maven's launcher sets it to the directory holding .mvn, which is the checkout's root.
        system.setProperty("maven.multiModuleProjectDirectory", places.checkout().toString());
        request.setSystemProperties(system);
        request.setUserProperties(options.user());
        request.setPomFile(pom.toFile());
        request.setModelSource(new FileModelSource(pom.toFile()));
        // The builder fills these in where they stand, and the next pom must see them as written.
        // In the files' order: of two profiles with a repository of one id, the later one's counts.
        List<String> order = settings.profileOrder();
        request.setProfiles(
                Stream.concat(settings.activeProfiles().stream(), decidedProfiles().stream())
                        .sorted(Comparator.comparingInt(profile -> order.indexOf(profile.getId())))
                        .map(Profile::clone)
                        .toList());
        List<String> active = new ArrayList<>(settings.activeProfileIds());
        active.addAll(options.activeProfiles());
        request.setActiveProfileIds(active);
        request.setInactiveProfileIds(options.inactiveProfiles());
        request.setModelResolver(new LocalRepositoryResolver(localRoots, places, parentUnread));
        return request;
    }

    // Maven's own default, and the parts its split local repository uses.
    static List<Path> localRoots(@Nullable String written, Path home) throws IOException {
        Path chosen =
                written == null ? null : Path.of(written.replace("${user.home}", home.toString()));
        // Empty is Maven's default too; a relative path would widen what is read to wherever this
        // process happens to run.
        Path base =
                chosen == null || !chosen.isAbsolute()
                        ? home.resolve(".m2").resolve("repository")
                        : chosen;
        List<Path> roots =
                new ArrayList<>(List.of(base, base.resolve("cached"), base.resolve("installed")));
        Path installed = base.resolve("installed");
        if (Files.isDirectory(installed)) {
            try (Stream<Path> parts = Files.list(installed)) {
                parts.filter(Files::isDirectory).sorted().forEach(roots::add);
            }
        }
        return roots;
    }

    /**
     * The checkout itself: Maven's own looks for a directory above it, and fails on finding none.
     */
    private record CheckoutRoot(Path checkout) implements RootLocator {
        @Override
        public Path findRoot(Path basedir) {
            return checkout;
        }

        @Override
        public Path findMandatoryRoot(Path basedir) {
            return checkout;
        }
    }

    /** The builder with its one pom reader guarded, and asking the machine for no activation. */
    private static final class GuardedFactory extends DefaultModelBuilderFactory {
        private final Places places;
        private final MachineCondition machineCondition;
        private @Nullable PomGuard guard;

        GuardedFactory(Places places, MachineCondition machineCondition) {
            this.places = places;
            this.machineCondition = machineCondition;
        }

        PomGuard guard() {
            return java.util.Objects.requireNonNull(guard);
        }

        @Override
        protected ModelProcessor newModelProcessor() {
            PomGuard created = new PomGuard(super.newModelProcessor(), places);
            // The builder asks first; the second is the super pom's, and reads nothing else.
            if (guard == null) {
                guard = created;
            }
            return created;
        }

        @Override
        protected ModelInterpolator newModelInterpolator() {
            return new StringVisitorModelInterpolator()
                    .setPathTranslator(newPathTranslator())
                    .setUrlNormalizer(newUrlNormalizer())
                    .setVersionPropertiesProcessor(newModelVersionPropertiesProcessor())
                    .setRootLocator(new CheckoutRoot(places.checkout()));
        }

        @Override
        protected ProfileActivator[] newProfileActivators() {
            List<ProfileActivator> activators = new ArrayList<>(List.of(machineCondition));
            for (ProfileActivator activator : super.newProfileActivators()) {
                if (activator instanceof PropertyProfileActivator
                        || activator instanceof FileProfileActivator) {
                    activators.add(activator);
                }
            }
            return activators.toArray(new ProfileActivator[0]);
        }
    }
}
