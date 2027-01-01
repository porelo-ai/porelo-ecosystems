package org.fuin.porelo.ecosystem.maven;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import org.apache.maven.model.Build;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.Model;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.fuin.porelo.ecosystem.shared.Place;
import org.jspecify.annotations.Nullable;

/** What an effective model's plugins are configured with, and where a value of it stands. */
final class PluginSettings {
    static final String ANTRUN = "org.apache.maven.plugins:maven-antrun-plugin";
    static final String COMPILER = "org.apache.maven.plugins:maven-compiler-plugin";
    static final String ENFORCER = "org.apache.maven.plugins:maven-enforcer-plugin";
    static final String EXEC = "org.codehaus.mojo:exec-maven-plugin";
    static final List<String> TEST_RUNNERS =
            List.of(
                    "org.apache.maven.plugins:maven-surefire-plugin",
                    "org.apache.maven.plugins:maven-failsafe-plugin");
    static final String NATIVE = "org.graalvm.buildtools:native-maven-plugin";
    static final String SPOTLESS = "com.diffplug.spotless:spotless-maven-plugin";

    private PluginSettings() {}

    static Place propertyPlace(Model model, String name, Places places) {
        InputLocation properties = model.getLocation("properties");
        InputLocation property = properties == null ? null : properties.getLocation(name);
        return places.of(property != null ? property : properties);
    }

    // A plugin's configuration, its executions', and what its management gives it, this first.
    static List<Xpp3Dom> configurations(Model model, String key) {
        Build build = model.getBuild();
        if (build == null) {
            return List.of();
        }
        Optional<Plugin> used =
                used(model).stream().filter(p -> p.getKey().equals(key)).findFirst();
        Stream<Plugin> managed =
                build.getPluginManagement() == null
                        ? Stream.empty()
                        : build.getPluginManagement().getPlugins().stream()
                                .filter(p -> p.getKey().equals(key));
        boolean mayBeUnlisted = key.equals(COMPILER) || TEST_RUNNERS.contains(key);
        if (used.isEmpty() && !mayBeUnlisted) {
            return List.of();
        }
        return Stream.concat(used.stream(), managed).flatMap(PluginSettings::settings).toList();
    }

    // What a used plugin's executions are configured with, each over what the plugin's own
    // configuration gives them all, and that one alone for a goal called by its name.
    static List<Xpp3Dom> mergedConfigurations(Model model, String key) {
        return used(model).stream()
                .filter(p -> p.getKey().equals(key))
                .flatMap(
                        plugin ->
                                settings(plugin)
                                        .map(
                                                own ->
                                                        own == plugin.getConfiguration()
                                                                ? own
                                                                : Xpp3Dom.mergeXpp3Dom(
                                                                        new Xpp3Dom(own),
                                                                        plugin.getConfiguration()
                                                                                        instanceof
                                                                                        Xpp3Dom all
                                                                                ? new Xpp3Dom(all)
                                                                                : null)))
                .map(Objects::requireNonNull)
                .toList();
    }

    static boolean usedConfigurationsAbsent(Model model, String key) {
        return used(model).stream().noneMatch(p -> p.getKey().equals(key));
    }

    static List<Xpp3Dom> managedConfigurations(Model model, String key) {
        Build build = model.getBuild();
        if (build == null || build.getPluginManagement() == null) {
            return List.of();
        }
        return build.getPluginManagement().getPlugins().stream()
                .filter(p -> p.getKey().equals(key))
                .flatMap(PluginSettings::settings)
                .toList();
    }

    static List<Xpp3Dom> usedConfigurations(Model model, String key) {
        return used(model).stream()
                .filter(p -> p.getKey().equals(key))
                .flatMap(PluginSettings::settings)
                .toList();
    }

    static Stream<Xpp3Dom> settings(Plugin plugin) {
        return Stream.concat(
                        Stream.of(plugin.getConfiguration()),
                        plugin.getExecutions().stream().map(PluginExecution::getConfiguration))
                .filter(Xpp3Dom.class::isInstance)
                .map(Xpp3Dom.class::cast);
    }

    static boolean pinsTheCompiler(Model model) {
        Build build = model.getBuild();
        if (build == null) {
            return false;
        }
        Stream<Plugin> managed =
                build.getPluginManagement() == null
                        ? Stream.empty()
                        : build.getPluginManagement().getPlugins().stream();
        return Stream.concat(used(model).stream(), managed)
                .anyMatch(p -> p.getKey().equals(COMPILER) && p.getVersion() != null);
    }

    static List<Plugin> used(Model model) {
        return model.getBuild() == null ? List.of() : model.getBuild().getPlugins();
    }

    static @Nullable Xpp3Dom rule(Xpp3Dom configuration, String name) {
        Xpp3Dom rules = configuration.getChild("rules");
        Xpp3Dom rule = rules == null ? null : rules.getChild(name);
        return rule == null ? null : rule.getChild("version");
    }

    static @Nullable InputLocation location(Xpp3Dom element) {
        return element.getInputLocation() instanceof InputLocation location
                ? Objects.requireNonNull(location)
                : null;
    }
}
