package org.fuin.porelo.ecosystem.gradle;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.PropertiesFile;

/**
 * The {@code gradle.properties} a build reads: the person's, which wins, and the checkout's. A
 * person keeps passwords there, so a value leaves this class only where a script makes an address
 * of it.
 */
final class GradleProperties {
    /** Its name in the checkout. */
    static final String FILE = "gradle.properties";

    /** The person's own, below the home. */
    static final String OWN = ".gradle/" + FILE;

    /** A property's value and where it stands. */
    record Property(String value, Place place) {
        /** Whether it stands in the person's own file, which a task does not have. */
        boolean yours() {
            return place.origin() == Origin.YOURS;
        }
    }

    private record Source(Path file, PropertiesFile values) {}

    private final List<Source> sources;
    private final FilePlaces places;

    /**
     * Reads both files.
     *
     * @param checkout the checkout
     * @param home the person's home
     * @param places how a place is written
     */
    GradleProperties(Path checkout, Path home, FilePlaces places) {
        this.places = places;
        this.sources =
                List.of(home.resolve(OWN), checkout.resolve(FILE)).stream()
                        .flatMap(
                                file ->
                                        PropertiesFile.read(file).stream()
                                                .map(values -> new Source(file, values)))
                        .toList();
    }

    /** What a script reads under a name, for an address alone. */
    Optional<Property> forAddress(String name) {
        return sources.stream()
                .flatMap(
                        s ->
                                s.values().value(name).stream()
                                        .map(value -> new Property(value, place(s, name))))
                .findFirst();
    }

    /** Where a name is set, without its value. */
    Optional<Place> placeOf(String name) {
        return sources.stream()
                .filter(s -> s.values().line(name) > 0)
                .map(s -> place(s, name))
                .findFirst();
    }

    private Place place(Source source, String name) {
        return places.of(source.file(), source.values().line(name));
    }
}
