package org.fuin.porelo.ecosystem.npm;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.JsonNode;
import org.fuin.porelo.ecosystem.shared.NotTheProgram;

/** Whether a package of the checkout is a desktop app or a web page, by signs no library has. */
final class ViewSigns {
    /** A framework, and its own file, which only an application of it holds. */
    private record Framework(String dependency, List<String> files) {
        Framework(String dependency, String... files) {
            this(dependency, List.of(files));
        }
    }

    private static final List<Framework> FRAMEWORKS =
            List.of(
                    new Framework("next", configs("next")),
                    new Framework("nuxt", configs("nuxt")),
                    new Framework("@sveltejs/kit", "src/app.html"),
                    new Framework("astro", configs("astro")),
                    new Framework("react-scripts", "public/index.html"),
                    new Framework("@angular/core", "angular.json"));
    private static final List<String> PAGE_LIBRARIES =
            List.of("react-dom", "vue", "svelte", "solid-js", "preact");
    private static final List<String> PAGES = List.of("index.html", "public/index.html");
    private static final Pattern NOT_THE_PROGRAM =
            Pattern.compile("(?:.*[_-])?(?:playgrounds?|templates?)(?:[_-].*)?");

    private ViewSigns() {}

    /** The one proposal for the checkout, if any package gives a sign. */
    static Optional<Finding> of(Checkout checkout) {
        List<Finding> views = new ArrayList<>();
        List<Workspaces.Package> packages = Workspaces.of(checkout);
        // Who makes a framework makes pages to try it, not a program.
        Set<String> own =
                packages.stream()
                        .flatMap(one -> one.manifest().at("name").stream())
                        .flatMap(name -> name.text().stream())
                        .collect(Collectors.toSet());
        for (Workspaces.Package one : packages) {
            if (!isLeftOut(checkout.root(), one.folder())) {
                view(checkout, one, own).ifPresent(views::add);
            }
        }
        return Answers.oneView(views);
    }

    private static boolean isLeftOut(Path root, Path folder) {
        return NotTheProgram.holds(root, folder)
                || StreamSupport.stream(root.relativize(folder).spliterator(), false)
                        .anyMatch(name -> NOT_THE_PROGRAM.matcher(name.toString()).matches());
    }

    private static Optional<Finding> view(
            Checkout checkout, Workspaces.Package one, Set<String> own) {
        Optional<JsonNode> electron = dependency(one, "electron");
        if (electron.isPresent()
                && one.manifest().at("main").isPresent()
                && one.manifest().at("peerDependencies", "electron").isEmpty()) {
            return Optional.of(
                    Answers.view(
                            false,
                            checkout.at(
                                    one.folder().resolve(Checkout.MANIFEST), electron.get().line()),
                            "a desktop app on Electron"));
        }
        for (Framework framework : FRAMEWORKS) {
            if (!own.contains(framework.dependency())
                    && dependency(one, framework.dependency()).isPresent()) {
                Optional<Path> file = first(one.folder(), framework.files());
                if (file.isPresent()) {
                    return page(checkout, file.get(), framework.dependency());
                }
            }
        }
        for (String library : PAGE_LIBRARIES) {
            if (!own.contains(library) && dependency(one, library).isPresent()) {
                return first(one.folder(), PAGES).flatMap(file -> page(checkout, file, library));
            }
        }
        return Optional.empty();
    }

    private static Optional<Finding> page(Checkout checkout, Path file, String with) {
        return Optional.of(
                Answers.view(true, checkout.at(file, 0), "a web page made with " + with));
    }

    // A peer dependency is what a library asks of the application that uses it.
    private static Optional<JsonNode> dependency(Workspaces.Package one, String name) {
        return Stream.of("dependencies", "devDependencies", "optionalDependencies")
                .flatMap(kind -> one.manifest().at(kind, name).stream())
                .findFirst();
    }

    private static Optional<Path> first(Path folder, List<String> files) {
        return files.stream().map(folder::resolve).filter(Files::isRegularFile).findFirst();
    }

    private static String[] configs(String name) {
        return Stream.of("js", "mjs", "cjs", "ts", "mts", "cts")
                .map(ending -> name + ".config." + ending)
                .toArray(String[]::new);
    }
}
