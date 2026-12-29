package org.fuin.porelo.ecosystem.pip;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.ProjectKind;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.api.ToolAsk;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.OwnFile;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Tools;

/** One reading of a checkout: what its files say, and the answer that grows from them. */
final class Reading {
    private final FilePlaces places;
    private final List<Finding> findings = new ArrayList<>();
    private final List<Tool> tools = new ArrayList<>();
    private final Set<Unplaced> unplaced = new LinkedHashSet<>();

    Reading(FilePlaces places) {
        this.places = places;
    }

    Path checkout() {
        return places.checkout();
    }

    /** A file's text, or empty when it is not there; one that is there and not read is named. */
    Optional<String> text(Path file, int most) {
        Optional<String> text = BoundedFile.text(file, most);
        if (text.isEmpty() && BoundedFile.unreadable(file, most)) {
            failed(file, 0, "is too large or cannot be read, so nothing in it is known");
        }
        return text;
    }

    Place place(Path file, int line) {
        return places.of(file, line);
    }

    void add(Finding finding) {
        findings.add(finding);
    }

    /** Names what stands in a file and cannot be taken into account. */
    void leftOut(Path file, int line, String note) {
        Place place = place(file, line);
        unplaced.add(new Unplaced(place.file(), place.line(), note, false));
    }

    /** The same for what may hide a host or a tool, saying where the person adds one. */
    void hidden(Path file, int line, String note) {
        leftOut(file, line, note + OwnFile.HOST_OR_TOOL);
    }

    /** Names a file that was not read, or what the build needs and a task will not have. */
    void failed(Path file, int line, String note) {
        Place place = place(file, line);
        unplaced.add(new Unplaced(place.file(), place.line(), note + OwnFile.HOST_OR_TOOL, true));
    }

    /** Adds a tool with the findings that set it up. */
    void tool(
            String key,
            String name,
            String version,
            String failure,
            List<ToolAsk> asks,
            List<Finding> by) {
        tools.add(Tools.tool(key, name, version, failure, asks, by));
    }

    Detection answer() {
        return new Detection(
                new ProjectKind("python", "Python"), findings, tools, List.copyOf(unplaced));
    }
}
