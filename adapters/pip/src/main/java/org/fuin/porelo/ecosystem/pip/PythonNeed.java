package org.fuin.porelo.ecosystem.pip;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.pip.ProjectFile.Written;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Workflows;

/**
 * Which Python a checkout needs. Ubuntu's is taken where it is enough; {@link ToolResolver} fetches
 * another where not.
 */
final class PythonNeed {
    /** The key that asks {@link ToolResolver} for a Python, its value the specifiers asked. */
    static final String VERSION = "python.version";

    private static final List<Integer> UBUNTU = List.of(3, 12, 3);
    private static final Pattern PINNED = Pattern.compile("(?:cpython-)?(3(?:\\.\\d{1,4}){0,2})");
    private static final Pattern SERIES = Pattern.compile("(3\\.\\d{1,4})(?:\\.\\d{1,4})?");
    private static final Pattern CLASSIFIER =
            Pattern.compile("Programming Language :: Python :: (3\\.\\d{1,4})");
    // Above every patch a series has.
    private static final int ANY_PATCH = 9999;

    private final Reading reading;
    private final ProjectFile project;
    private final IniFile setup;
    private final List<Asked> asked = new ArrayList<>();
    private boolean unread;

    /** What one place asks. */
    private record Asked(VersionRange range, Place place, String where) {}

    /** A series such as 3.13 that the project says it runs on. */
    private record Named(List<Integer> series, Place place, String where) {
        String text() {
            return series.get(0) + "." + series.get(1);
        }
    }

    PythonNeed(Reading reading, ProjectFile project, IniFile setup) {
        this.reading = reading;
        this.project = project;
        this.setup = setup;
    }

    /**
     * Adds the Python the image needs.
     *
     * @param uv whether uv runs the project
     * @return whether Ubuntu's own is enough
     */
    boolean collect(boolean uv) {
        read(uv);
        List<Named> workflows = workflows();
        if (asked.isEmpty() && !unread) {
            (workflows.isEmpty() ? classifiers() : workflows)
                    .stream()
                            .max(
                                    Comparator.comparing(PythonNeed::isUbuntus)
                                            .thenComparing(newest()))
                            .ifPresent(
                                    one ->
                                            asked.add(
                                                    new Asked(
                                                            VersionRange.of(
                                                                    "==" + one.text() + ".*"),
                                                            one.place(),
                                                            one.where())));
        }
        // pip installs a dependency group from 25.1 on; Ubuntu's is 24.0.
        boolean groups = !uv && project.holds("dependency-groups");
        boolean ubuntus = asked.stream().allMatch(one -> one.range().allows(UBUNTU)) && !groups;
        Place place = place(groups);
        if (ubuntus) {
            // python-is-python3 is the command 'python', which Ubuntu lacks.
            for (String name :
                    List.of("python3", "python3-pip", "python3-venv", "python-is-python3")) {
                reading.add(Answers.imagePackage(name, place, why() + "; Ubuntu's 3.12 is enough"));
            }
        } else {
            fetched(place, groups, workflows);
        }
        // Ubuntu's pip refuses to install without it. As the site folder is root's, pip then
        // installs into ~/.local, whose bin stands on a task's path.
        reading.add(
                Answers.tool(
                        "env.PIP_BREAK_SYSTEM_PACKAGES",
                        "1",
                        place,
                        "lets pip install into the task user's own folder"));
        return ubuntus;
    }

    private void fetched(Place place, boolean groups, List<Named> workflows) {
        VersionRange range = new VersionRange(List.of());
        for (Asked one : asked) {
            range = range.and(one.range());
        }
        StringBuilder note = new StringBuilder(why());
        note.append(
                groups
                        ? "; the dependency groups need pip 25.1, and Ubuntu has 24.0"
                        : "; Ubuntu's 3.12.3 is not in it");
        Optional<Named> newest =
                classifiers().stream().max(newest()).or(() -> workflows.stream().max(newest()));
        // Newer than the project says it runs on is not what it asks.
        if (newest.isPresent() && !range.exact() && reaches(range, newest.get().series())) {
            range = range.and(VersionRange.of("<=" + newest.get().text() + ".*"));
            note.append("; ").append(newest.get().where()).append(", the newest named");
        }
        reading.add(Answers.tool(VERSION, range.written(), place, note.toString()));
    }

    private static boolean reaches(VersionRange range, List<Integer> series) {
        return range.allows(series)
                || range.allows(List.of(series.get(0), series.get(1), ANY_PATCH));
    }

    private Place place(boolean groups) {
        if (!asked.isEmpty()) {
            return asked.getFirst().place();
        }
        return groups
                ? reading.place(project.file(), project.line("dependency-groups"))
                : new Place("", 0, Origin.MACHINE);
    }

    private String why() {
        if (asked.isEmpty()) {
            return unread
                    ? "the Python asked could not be read"
                    : "nothing in the checkout names a Python";
        }
        return String.join(" and ", asked.stream().map(Asked::where).toList());
    }

    private void read(boolean uv) {
        pin(uv);
        specifier(project.text("project", "requires-python"), project.file());
        specifier(project.text("tool", "poetry", "dependencies", "python"), project.file());
        Path file = reading.checkout().resolve("setup.cfg");
        List<IniFile.Line> requires = setup.value("options", "python_requires");
        if (!requires.isEmpty()) {
            String text = String.join("", requires.stream().map(IniFile.Line::text).toList());
            specifier(text, reading.place(file, requires.getFirst().number()));
        }
    }

    private void pin(boolean uv) {
        Path file = reading.checkout().resolve(".python-version");
        List<String> lines = reading.text(file, BoundedFile.BY_HAND).orElse("").lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            String version = lines.get(i).strip();
            if (version.isEmpty() || version.startsWith("#")) {
                continue;
            }
            Matcher plain = PINNED.matcher(version);
            Place place = reading.place(file, i + 1);
            if (plain.matches()) {
                String named = plain.group(1);
                boolean patch = VersionRange.numbers(named).size() > 2;
                take(
                        VersionRange.of("==" + named + (patch ? "" : ".*")),
                        place,
                        ".python-version names " + named);
                if (uv && patch) {
                    reading.leftOut(
                            file,
                            i + 1,
                            "names one patch, and uv takes no other: where the image holds a newer"
                                    + " one, uv runs only with UV_PYTHON naming the series");
                }
            } else {
                unknown(place, ".python-version names no release of CPython");
            }
            // The first is the one 'python' stands for.
            return;
        }
    }

    private void specifier(Optional<Written> written, Path file) {
        written.ifPresent(one -> specifier(one.text(), reading.place(file, one.line())));
    }

    private void specifier(String text, Place place) {
        try {
            VersionRange range = VersionRange.of(text);
            take(range, place, place.file() + " asks " + range.written());
        } catch (IllegalArgumentException e) {
            unknown(place, "the Python asked is written in a form that is not read");
        }
    }

    // The vendor keeps only the newest patch of each series.
    private void take(VersionRange range, Place place, String where) {
        VersionRange newer = range.orNewerPatch();
        asked.add(
                new Asked(
                        newer,
                        place,
                        where
                                + (newer.equals(range)
                                        ? ""
                                        : ", in whose place a newer patch of it stands, as no"
                                                + " older one is offered")));
    }

    private void unknown(Place place, String note) {
        unread = true;
        reading.add(Answers.unknown(Finding.Part.TOOLS, "python.asked", place, note));
    }

    private List<Named> classifiers() {
        List<Named> named = new ArrayList<>();
        for (Written one : project.texts("project", "classifiers")) {
            classifier(named, one.text(), reading.place(project.file(), one.line()));
        }
        Path file = reading.checkout().resolve("setup.cfg");
        for (IniFile.Line one : setup.value("metadata", "classifiers")) {
            classifier(named, one.text(), reading.place(file, one.number()));
        }
        return named;
    }

    private static void classifier(List<Named> named, String text, Place place) {
        Matcher series = CLASSIFIER.matcher(text);
        if (series.matches()) {
            named.add(
                    new Named(
                            VersionRange.numbers(series.group(1)),
                            place,
                            "the classifiers name " + series.group(1)));
        }
    }

    private List<Named> workflows() {
        List<Named> named = new ArrayList<>();
        for (Workflows.Input input :
                Workflows.inputs(reading.checkout(), "actions/setup-python", "python-version")) {
            Matcher series = SERIES.matcher(input.value());
            if (series.matches()) {
                named.add(
                        new Named(
                                VersionRange.numbers(series.group(1)),
                                input.place(),
                                input.place().file() + " sets up Python " + series.group(1)));
            }
        }
        return named;
    }

    private static Comparator<Named> newest() {
        return (one, other) -> VersionRange.compare(one.series(), other.series());
    }

    private static boolean isUbuntus(Named named) {
        return named.series().equals(UBUNTU.subList(0, 2));
    }
}
