package org.fuin.porelo.ecosystem.maven;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Model;
import org.apache.maven.model.building.DefaultModelBuildingRequest;
import org.apache.maven.model.management.DefaultDependencyManagementInjector;

/** The modules of one build, and what one of them brings into another. */
final class BuildModules {
    private static final Set<String> HANDED_ON = Set.of("compile", "runtime");

    private final Map<String, List<Dependency>> dependencies = new HashMap<>();

    void add(Model model) {
        dependencies.put(key(model.getGroupId(), model.getArtifactId()), managed(model));
    }

    /**
     * The dependencies through which other modules of the build bring a group's artifacts into one,
     * as Maven hands dependencies on.
     *
     * @param model the module
     * @param group the group
     * @return the module's dependencies that do, its parents' included
     */
    List<Dependency> bringing(Model model, String group) {
        return model.getDependencies().stream()
                .filter(dependency -> handsOn(key(dependency), group))
                .toList();
    }

    private boolean handsOn(String module, String group) {
        Deque<String> open = new ArrayDeque<>(List.of(module));
        Set<String> seen = new HashSet<>();
        while (!open.isEmpty()) {
            String next = open.pop();
            if (!seen.add(next)) {
                continue;
            }
            for (Dependency dependency : dependencies.getOrDefault(next, List.of())) {
                if (isHandedOn(dependency)) {
                    if (group.equals(dependency.getGroupId())
                            && !"pom".equals(dependency.getType())) {
                        return true;
                    }
                    open.push(key(dependency));
                }
            }
        }
        return false;
    }

    private static boolean isHandedOn(Dependency dependency) {
        String scope = dependency.getScope();
        return !dependency.isOptional() && (scope == null || HANDED_ON.contains(scope));
    }

    // The model as it is built here does not hold what the management sets, such as a scope.
    private static List<Dependency> managed(Model model) {
        Model merged = model.clone();
        new DefaultDependencyManagementInjector()
                .injectManagement(merged, new DefaultModelBuildingRequest(), problem -> {});
        return List.copyOf(merged.getDependencies());
    }

    private static String key(Dependency dependency) {
        return key(dependency.getGroupId(), dependency.getArtifactId());
    }

    private static String key(String group, String artifact) {
        return group + ":" + artifact;
    }
}
