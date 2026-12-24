package org.fuin.porelo.ecosystem.npm;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.fuin.porelo.ecosystem.api.EcosystemRefused;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.JsonNode;
import org.fuin.porelo.ecosystem.shared.Place;

/** The checkout asked about with the home beside it, and the places of what stands in them. */
final class Checkout {
    static final String MANIFEST = "package.json";

    private final Path root;
    private final Path home;
    private final FilePlaces places;
    private final JsonNode manifest;

    private Checkout(Path root, Path home, JsonNode manifest) {
        this.root = root;
        this.home = home;
        this.places =
                new FilePlaces(
                        root,
                        home,
                        home.resolve(".npmrc"),
                        home.resolve(".yarnrc"),
                        home.resolve(".yarnrc.yml"));
        this.manifest = manifest;
    }

    /**
     * Opens a checkout by its manifest.
     *
     * @throws EcosystemRefused when there is none, or it cannot be read
     */
    static Checkout open(Path directory, Path home) {
        Path root = directory.toAbsolutePath();
        Path file = root.resolve(MANIFEST);
        if (!Files.isRegularFile(file)) {
            throw new EcosystemRefused(EcosystemRefused.Reason.NOT_RECOGNIZED, "");
        }
        String text =
                BoundedFile.text(file, BoundedFile.BY_HAND)
                        .orElseThrow(() -> unreadable("is too large or cannot be read"));
        try {
            return new Checkout(root, home, JsonNode.parse(text));
        } catch (IOException e) {
            throw unreadable("holds " + e.getMessage());
        }
    }

    Path root() {
        return root;
    }

    /** The root's {@code package.json}. */
    JsonNode manifest() {
        return manifest;
    }

    Path file(String name) {
        return root.resolve(name);
    }

    Path homeFile(String name) {
        return home.resolve(name);
    }

    Place at(Path file, int line) {
        return places.of(file, line);
    }

    Place inManifest(JsonNode node) {
        return at(file(MANIFEST), node.line());
    }

    /** The packages the manifest itself depends on, each with where it says so. */
    Map<String, Place> dependencies() {
        Map<String, Place> all = new LinkedHashMap<>();
        for (String kind : List.of("dependencies", "devDependencies", "optionalDependencies")) {
            manifest.at(kind).stream()
                    .flatMap(one -> one.members().entrySet().stream())
                    .forEach(one -> all.putIfAbsent(one.getKey(), inManifest(one.getValue())));
        }
        return all;
    }

    private static EcosystemRefused unreadable(String why) {
        return new EcosystemRefused(EcosystemRefused.Reason.UNREADABLE, MANIFEST + " " + why);
    }
}
