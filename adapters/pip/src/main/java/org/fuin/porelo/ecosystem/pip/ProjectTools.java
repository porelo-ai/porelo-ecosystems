package org.fuin.porelo.ecosystem.pip;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.pip.ProjectFile.Written;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Tools;

/** What a checkout is built with beside its Python: uv, make and a compiler. */
final class ProjectTools {
    /** The key that asks {@link ToolResolver} for uv, its value the specifiers asked. */
    static final String UV = "uv.version";

    private static final Pattern NAME = Pattern.compile("^[A-Za-z0-9._-]+");
    // Build requirements that compile C or C++, as their own documentation says.
    private static final List<String> COMPILES =
            List.of(
                    "cython",
                    "cffi",
                    "pybind11",
                    "nanobind",
                    "mypy",
                    "meson-python",
                    "scikit-build",
                    "scikit-build-core");
    private static final List<String> COMPILES_RUST = List.of("maturin", "setuptools-rust");

    private static final List<Runner> RUNNERS =
            List.of(
                    new Runner("poetry", List.of("poetry.lock"), ""),
                    new Runner("pdm", List.of("pdm.lock"), ""),
                    new Runner("pipenv", List.of("Pipfile"), ""),
                    new Runner("tox", List.of("tox.ini", "tox.toml"), "tox:tox"),
                    new Runner("nox", List.of("noxfile.py"), ""));

    private final Reading reading;
    private final ProjectFile project;
    private final IniFile setup;
    private final ProjectFile uvToml;

    /** A tool that installs or tests a project, and what shows that one uses it. */
    private record Runner(String name, List<String> files, String section) {}

    ProjectTools(Reading reading, ProjectFile project, ProjectFile uvToml, IniFile setup) {
        this.reading = reading;
        this.project = project;
        this.setup = setup;
        this.uvToml = uvToml;
    }

    /** Adds uv where the project is set up for it, and answers whether it is. */
    boolean uv() {
        Path lock = reading.checkout().resolve("uv.lock");
        Place place;
        if (project.holds("tool", "uv")) {
            place = reading.place(project.file(), project.line("tool", "uv"));
        } else if (Files.isRegularFile(lock)) {
            place = reading.place(lock, 1);
        } else {
            return false;
        }
        // Beside a uv.toml, uv does not read this from the project file.
        boolean own = Files.isRegularFile(uvToml.file());
        Optional<Written> asked =
                own
                        ? uvToml.text("required-version")
                        : project.text("tool", "uv", "required-version");
        if (asked.isPresent()) {
            place = reading.place((own ? uvToml : project).file(), asked.get().line());
        }
        reading.add(
                Answers.tool(
                        UV,
                        asked.map(Written::text).orElse(""),
                        place,
                        "the project is set up for uv"));
        Place at = place;
        reading.tool(
                "uv",
                "uv",
                "",
                Tools.NOT_LOOKED_UP,
                asked.flatMap(one -> Tools.ask(one.text(), at)).stream().toList(),
                List.of());
        return true;
    }

    /**
     * Adds make and the compiler, and names what is not installed.
     *
     * @param uv whether uv runs the project, and so its tools too
     * @param ubuntusPython whether Python is Ubuntu's, whose headers are a package of their own
     */
    void others(boolean uv, boolean ubuntusPython) {
        for (String name : List.of("GNUmakefile", "makefile", "Makefile")) {
            Path makefile = reading.checkout().resolve(name);
            if (Files.isRegularFile(makefile)) {
                reading.add(
                        Answers.imagePackage(
                                "make", reading.place(makefile, 0), "the checkout has a makefile"));
                break;
            }
        }
        compilers(ubuntusPython);
        if (!uv) {
            RUNNERS.forEach(this::runner);
        }
        Path script = reading.checkout().resolve("setup.py");
        if (Files.isRegularFile(script)) {
            reading.hidden(
                    script,
                    0,
                    "is not run, so a Python, a package or a compiler that only it asks for is"
                            + " not known");
        }
    }

    private void compilers(boolean ubuntusPython) {
        boolean compiler = false;
        for (Written requirement : project.texts("build-system", "requires")) {
            Matcher name = NAME.matcher(requirement.text());
            String backend =
                    name.find() ? name.group().toLowerCase(Locale.ROOT).replace('_', '-') : "";
            Place place = reading.place(project.file(), requirement.line());
            if (COMPILES.contains(backend) && !compiler) {
                compiler = true;
                String note = "the build compiles with " + backend;
                reading.add(Answers.imagePackage("g++", place, note));
                if (ubuntusPython) {
                    reading.add(Answers.imagePackage("python3-dev", place, note));
                } else {
                    // The fetched Python names the clang it was built with, and setuptools runs it.
                    String why = note + "; the fetched Python names clang, which is not there";
                    reading.add(Answers.tool("env.CC", "cc", place, why));
                    reading.add(Answers.tool("env.CXX", "c++", place, why));
                }
            } else if (COMPILES_RUST.contains(backend)) {
                reading.failed(
                        project.file(),
                        requirement.line(),
                        "the build compiles Rust with " + backend + ", which is not installed");
            }
        }
    }

    // Each installs from the index with pip, and none of their versions is named here.
    private void runner(Runner runner) {
        Path file = project.file();
        int line = project.line("tool", runner.name());
        if (!project.holds("tool", runner.name())) {
            Optional<Path> own =
                    runner.files().stream()
                            .map(reading.checkout()::resolve)
                            .filter(Files::isRegularFile)
                            .findFirst();
            if (own.isEmpty() && !setup.holds(runner.section())) {
                return;
            }
            file = own.orElse(reading.checkout().resolve("setup.cfg"));
            line = 0;
        }
        reading.leftOut(
                file,
                line,
                "is read by %1$s, which is not in the image: 'pip install %1$s' puts it on the path; the task has one Python only"
                        .formatted(runner.name()));
    }
}
