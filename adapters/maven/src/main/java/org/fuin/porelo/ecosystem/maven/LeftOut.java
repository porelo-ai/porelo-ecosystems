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

    /** Takes a remark. */
    void add(Place place, String note) {
        add(Unplaced.remark(note, place));
    }

    /** Takes what the build needs and a task will not have. */
    void failed(Place place, String note) {
        add(Unplaced.failure(note, place));
    }

    private void add(Unplaced one) {
        if (seen.add(one.place().file() + "\n" + one.note())) {
            unplaced.add(one);
        }
    }

    List<Unplaced> all() {
        return List.copyOf(unplaced);
    }
}
