package org.fuin.porelo.ecosystem.maven;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Unplaced;

/**
 * What a build may need that the answer leaves out, in the order the models and their parts are
 * read, once for each file and note: one list, shared by every reader that leaves something out.
 */
final class LeftOut {
    private final List<Unplaced> unplaced = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();

    void add(Place place, String note) {
        if (seen.add(place.file() + "\n" + note)) {
            unplaced.add(new Unplaced(note, place));
        }
    }

    List<Unplaced> all() {
        return List.copyOf(unplaced);
    }
}
