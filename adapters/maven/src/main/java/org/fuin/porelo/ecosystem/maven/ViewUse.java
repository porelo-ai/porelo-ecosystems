package org.fuin.porelo.ecosystem.maven;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Model;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.Profile;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.JavaViews;
import org.fuin.porelo.ecosystem.shared.NotTheProgram;
import org.fuin.porelo.ecosystem.shared.Place;
import org.jspecify.annotations.Nullable;

/** Whether a build makes a program with a window or pages, by its effective models and sources. */
final class ViewUse {
    // Those that make a program of a main class. exec-maven-plugin runs generators with one too, so
    // only the command it runs counts.
    private static final Set<String> PROGRAM_MAKERS =
            Set.of(
                    "maven-jar-plugin",
                    "maven-assembly-plugin",
                    "maven-shade-plugin",
                    "javafx-maven-plugin",
                    "launch4j-maven-plugin",
                    "appassembler-maven-plugin",
                    "jpackage-maven-plugin");
    // It makes a program and nothing else, so its name is enough.
    private static final Pattern JPACKAGE = Pattern.compile("(?:.*[/\\\\])?jpackage(?:\\.exe)?");
    private static final Set<String> MAIN_CLASS = Set.of("mainClass", "Main-Class");
    private static final Set<String> JAVAFX =
            Set.of("org.openjfx:javafx-controls", "org.openjfx:javafx-fxml");
    private static final Set<String> QUARKUS_TEMPLATES =
            Set.of(
                    "io.quarkus:quarkus-rest-qute",
                    "io.quarkus:quarkus-resteasy-qute",
                    "io.quarkus:quarkus-qute",
                    "io.quarkiverse.qute.web:quarkus-qute-web",
                    "io.quarkiverse.freemarker:quarkus-freemarker");
    private static final Set<String> OF_THE_PROGRAM = Set.of("compile", "runtime");

    private final List<Path> modules = new ArrayList<>();
    private final List<Path> sources = new ArrayList<>();
    private boolean makesAProgram;
    private boolean springBoot;
    private boolean quarkus;
    private @Nullable Place vaadin;
    private @Nullable Place javafx;
    private @Nullable Place springTemplate;
    private @Nullable Place quarkusTemplate;
    private @Nullable Places places;

    /** Takes in one pom's effective model. */
    void read(Model model, Places places) {
        this.places = places;
        if (model.getPomFile() == null) {
            return;
        }
        Path folder = Places.realOrNormal(model.getPomFile().toPath()).resolveSibling("");
        if (!folder.startsWith(places.checkout())
                || NotTheProgram.holds(places.checkout(), folder)) {
            return;
        }
        modules.add(folder);
        sources(model, folder, places).ifPresent(sources::add);
        for (Plugin plugin : PluginSettings.used(model)) {
            plugin(model, plugin, places);
        }
        MachineCondition machine = new MachineCondition(places.checkout());
        // Such a profile stays off, but that it makes a program is true wherever it is on.
        makesAProgram |=
                model.getProfiles().stream()
                        .filter(one -> machine.of(one.getActivation()) != null)
                        .map(Profile::getBuild)
                        .filter(Objects::nonNull)
                        .flatMap(build -> build.getPlugins().stream())
                        .anyMatch(one -> startsAProgram(one, PluginSettings.settings(one)));
        List<Dependency> own =
                BuildModules.managed(model).stream().filter(ViewUse::isOfTheProgram).toList();
        javafx = javafx != null ? javafx : first(own, JAVAFX::contains, places);
        springTemplate =
                springTemplate != null
                        ? springTemplate
                        : first(own, JavaViews::isSpringTemplate, places);
        quarkusTemplate =
                quarkusTemplate != null
                        ? quarkusTemplate
                        : first(own, QUARKUS_TEMPLATES::contains, places);
    }

    /** The one proposal for the build, if it gives a sign. */
    Optional<Finding> finding() {
        // The sources are searched only when nothing cheaper has answered.
        Places at = places;
        return at == null ? Optional.empty() : pages(at).or(() -> window(at));
    }

    private Optional<Finding> pages(Places places) {
        if (vaadin != null) {
            return Optional.of(Answers.view(true, vaadin, "pages made with Vaadin"));
        }
        return framework(
                        springBoot,
                        springTemplate,
                        JavaViews.springPage(modules),
                        "Spring Boot",
                        places)
                .or(() -> framework(quarkus, quarkusTemplate, quarkusPage(), "Quarkus", places));
    }

    private static Optional<Finding> framework(
            boolean used, @Nullable Place template, Optional<Path> page, String name, Places at) {
        if (!used) {
            return Optional.empty();
        }
        return Optional.ofNullable(template)
                .or(() -> page.map(file -> at.of(file, 0)))
                .map(sign -> Answers.view(true, sign, "pages a " + name + " program serves"));
    }

    private Optional<Path> quarkusPage() {
        return modules.stream()
                .map(module -> module.resolve("src/main/resources/META-INF/resources/index.html"))
                .filter(Files::isRegularFile)
                .findFirst();
    }

    private Optional<Finding> window(Places places) {
        if (!makesAProgram) {
            return Optional.empty();
        }
        if (javafx != null) {
            return Optional.of(Answers.view(false, javafx, "a program made with JavaFX"));
        }
        return JavaViews.swing(sources)
                .map(
                        found ->
                                Answers.view(
                                        false,
                                        places.of(found.file(), found.line()),
                                        JavaViews.SWING));
    }

    private void plugin(Model model, Plugin plugin, Places places) {
        String key = plugin.getKey();
        springBoot |= key.equals("org.springframework.boot:spring-boot-maven-plugin");
        quarkus |= plugin.getArtifactId().equals("quarkus-maven-plugin");
        if (vaadin == null && key.equals("com.vaadin:vaadin-maven-plugin")) {
            vaadin = places.of(plugin.getLocation(""));
        }
        makesAProgram |= startsAProgram(plugin, PluginSettings.configurations(model, key).stream());
    }

    private static boolean startsAProgram(Plugin plugin, Stream<Xpp3Dom> settings) {
        return plugin.getKey().equals(PluginSettings.EXEC)
                ? settings.anyMatch(ViewUse::runsJpackage)
                : PROGRAM_MAKERS.contains(plugin.getArtifactId())
                        && settings.anyMatch(ViewUse::namesAMainClass);
    }

    private static boolean runsJpackage(Xpp3Dom setting) {
        Xpp3Dom executable = setting.getChild("executable");
        String command = executable == null ? null : executable.getValue();
        return command != null && JPACKAGE.matcher(command.strip()).matches();
    }

    private static boolean namesAMainClass(Xpp3Dom element) {
        String value = element.getValue();
        return MAIN_CLASS.contains(element.getName()) && value != null && !value.isBlank()
                || Stream.of(element.getChildren()).anyMatch(ViewUse::namesAMainClass);
    }

    private static boolean isOfTheProgram(Dependency dependency) {
        String scope = dependency.getScope();
        return !dependency.isOptional() && (scope == null || OF_THE_PROGRAM.contains(scope));
    }

    private static @Nullable Place first(
            List<Dependency> dependencies, Predicate<String> wanted, Places places) {
        return dependencies.stream()
                .filter(one -> wanted.test(one.getGroupId() + ":" + one.getArtifactId()))
                .findFirst()
                .map(one -> places.of(one.getLocation("")))
                .orElse(null);
    }

    private static Optional<Path> sources(Model model, Path folder, Places places) {
        String named = model.getBuild() == null ? null : model.getBuild().getSourceDirectory();
        try {
            Path sources =
                    Places.realOrNormal(
                            folder.resolve(
                                    named == null || named.contains("${")
                                            ? "src/main/java"
                                            : named));
            return sources.startsWith(places.checkout()) ? Optional.of(sources) : Optional.empty();
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
    }
}
