package org.fuin.porelo.ecosystem.pip;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.NotTheProgram;
import org.fuin.porelo.ecosystem.shared.Workflows;

/** What a project says it needs when it runs, and the commands that start it. */
final class ProjectParts {
    /** A library by its normal name, and where it is asked for. */
    record Library(String name, Path file, int line) {}

    /**
     * A command the project is started by.
     *
     * @param window whether it is declared to open one
     * @param module the module it runs
     */
    record Start(boolean window, String module, Path file, int line) {}

    private static final Pattern NAME =
            Pattern.compile("^([A-Za-z0-9][\\w.-]*)\\s*(?:\\[[^\\]]*\\])?([^;]*)(;.*)?$");
    // An option for one platform that is not a task's, or for an extra.
    private static final Pattern NOT_HERE =
            Pattern.compile(
                    "\\bextra\\b|==\\s*[\"'](?:win32|darwin|cygwin|nt|Windows|Darwin)[\"']");
    private static final Pattern NOT_TO_RUN =
            Pattern.compile(
                    "(?<![a-z])(?:dev|develop|development|tests?|testing|docs?|lint|ci|build"
                            + "|optional|extras?|examples?|typing|types)(?![a-z])");
    // An entry with an extra in brackets behind it is optional.
    private static final Pattern START =
            Pattern.compile("^\\s*([\\w.]+)\\s*(?::\\s*[\\w.]+)?\\s*$");
    private static final Pattern ENTRY = Pattern.compile("^\\s*[^=\\s][^=]*=(.*)$");

    private final Path checkout;
    private final List<Library> libraries = new ArrayList<>();
    private final List<Start> starts = new ArrayList<>();
    private final boolean packaged;
    private final boolean namesItsNeeds;
    private final Set<String> own;
    private boolean requirementsFile;

    ProjectParts(Reading reading, ProjectFile project, IniFile setup) {
        this.checkout = reading.checkout();
        Path setupFile = checkout.resolve("setup.cfg");
        Path script = checkout.resolve("setup.py");
        this.packaged =
                project.holds("build-system")
                        || project.isTrue("tool", "uv", "package")
                        || project.holds("tool", "poetry")
                        || setup.holds("metadata")
                        || setup.holds("options")
                        || Files.isRegularFile(script);
        this.namesItsNeeds = project.holds("project", "dependencies");
        this.own = own(project);
        project(project);
        for (IniFile.Line line : setup.value("options", "install_requires")) {
            library(line.text(), setupFile, line.number());
        }
        for (IniFile.Line line : setup.value("options", "scripts")) {
            installed(line.text(), setupFile, line.number());
        }
        entries(setup, "options.entry_points", setupFile, 0);
        reading.text(script, BoundedFile.BY_HAND)
                .ifPresent(text -> script(new SetupScript(text), script));
        requirements(reading);
    }

    /** What it needs to run; what is optional or only for development is not among it. */
    List<Library> libraries() {
        return List.copyOf(libraries);
    }

    /** The commands it declares, but for the optional ones and those of its tests. */
    List<Start> starts() {
        return List.copyOf(starts);
    }

    /** Whether it is run from its folder: nothing packages it, and it says what it needs. */
    boolean isLoose() {
        return !packaged && (requirementsFile || namesItsNeeds);
    }

    /**
     * Whether a library is developed in this checkout, so that naming it makes no program of it.
     */
    boolean isOwn(Library library) {
        return own.contains(library.name());
    }

    private Set<String> own(ProjectFile project) {
        return project.keys("tool", "uv", "sources").stream()
                .filter(
                        name ->
                                project.isTrue("tool", "uv", "sources", name, "workspace")
                                        || project.text("tool", "uv", "sources", name, "path")
                                                .filter(one -> isInside(one.text()))
                                                .isPresent())
                .map(ProjectParts::normal)
                .collect(Collectors.toSet());
    }

    private boolean isInside(String path) {
        try {
            return checkout.resolve(path).normalize().startsWith(checkout);
        } catch (InvalidPathException e) {
            return false;
        }
    }

    private void project(ProjectFile project) {
        project.texts("project", "dependencies")
                .forEach(one -> library(one.text(), project.file(), one.line()));
        project.texts("project", "gui-scripts")
                .forEach(one -> start(true, one.text(), project.file(), one.line()));
        project.texts("project", "scripts")
                .forEach(one -> start(false, one.text(), project.file(), one.line()));
        project.texts("tool", "poetry", "scripts")
                .forEach(one -> start(false, one.text(), project.file(), one.line()));
        for (String name : project.keys("tool", "poetry", "dependencies")) {
            if (!project.isTrue("tool", "poetry", "dependencies", name, "optional")) {
                library(name, project.file(), project.line("tool", "poetry", "dependencies", name));
            }
        }
    }

    private void script(SetupScript script, Path file) {
        script.list("install_requires").forEach(one -> library(one.text(), file, one.line()));
        script.list("scripts").forEach(one -> installed(one.text(), file, one.line()));
        for (String kind : List.of("gui_scripts", "console_scripts")) {
            script.list(kind).forEach(one -> entry(kind, one.text(), file, one.line()));
        }
        for (SetupScript.Quoted text : script.longTexts()) {
            entries(IniFile.parse(text.text()), "", file, text.line() - 1);
        }
    }

    // In a section's value in setup.cfg, and in a section of its own in setup.py.
    private void entries(IniFile file, String section, Path at, int before) {
        for (String kind : List.of("gui_scripts", "console_scripts")) {
            if (section.isEmpty()) {
                file.values(kind)
                        .forEach(
                                one ->
                                        start(
                                                kind.startsWith("gui"),
                                                one.text(),
                                                at,
                                                before + one.number()));
            } else {
                file.value(section, kind)
                        .forEach(one -> entry(kind, one.text(), at, before + one.number()));
            }
        }
    }

    private void entry(String kind, String text, Path file, int line) {
        Matcher entry = ENTRY.matcher(text);
        if (entry.matches()) {
            start(kind.startsWith("gui"), entry.group(1), file, line);
        }
    }

    private void start(boolean window, String target, Path file, int line) {
        Matcher start = START.matcher(target);
        if (start.matches()
                && !NotTheProgram.holds(
                        checkout, checkout.resolve(start.group(1).replace('.', '/')))) {
            starts.add(new Start(window, start.group(1), file, line));
        }
    }

    // A script installed as it is, named by its path and not by a module.
    private void installed(String path, Path file, int line) {
        if (!path.isBlank() && !NotTheProgram.holds(checkout, checkout.resolve(path.strip()))) {
            starts.add(new Start(false, path.strip().replaceFirst("\\.py$", ""), file, line));
        }
    }

    private void requirements(Reading reading) {
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> found =
                Files.newDirectoryStream(checkout, "*requirements*.txt")) {
            found.forEach(files::add);
        } catch (IOException | DirectoryIteratorException e) {
            // The hosts' reading names a folder that cannot be listed.
            return;
        }
        files.sort(Comparator.naturalOrder());
        for (Path file : files) {
            String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
            if (!Workflows.inCheckout(checkout, file)
                    || NOT_TO_RUN.matcher(name.replace("requirements", "")).find()) {
                continue;
            }
            requirementsFile = true;
            List<String> lines =
                    reading.text(file, BoundedFile.BY_HAND).orElse("").lines().toList();
            for (int i = 0; i < lines.size(); i++) {
                library(lines.get(i).replaceFirst("(?:^|\\s)#.*", ""), file, i + 1);
            }
        }
    }

    private static String normal(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[-_.]+", "-");
    }

    private void library(String written, Path file, int line) {
        Matcher named = NAME.matcher(written.strip());
        if (named.matches()
                && (named.group(3) == null || !NOT_HERE.matcher(named.group(3)).find())) {
            libraries.add(new Library(normal(named.group(1)), file, line));
        }
    }
}
