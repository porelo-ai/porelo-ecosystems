package org.fuin.porelo.ecosystem.pip;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Harm prevented: a task gets a Python the project does not run on. */
class ThePythonTest {
    @TempDir Path root;
    private Checkout c;

    @BeforeEach
    void checkout() throws IOException {
        c = new Checkout(root);
    }

    @Test
    void ubuntusPythonIsTakenWhereItIsEnough() throws IOException {
        c.write("pyproject.toml", "[project]\nname = \"a\"\nrequires-python = \">=3.10\"\n");

        Finding python = c.one("package.python3");

        assertThat(python.file()).as("where the version is asked").isEqualTo("pyproject.toml");
        assertThat(python.line()).as("the line of requires-python").isEqualTo(3);
        assertThat(c.keys())
                .as("pip, venv, the command python and what lets pip install")
                .contains(
                        "package.python3-pip",
                        "package.python3-venv",
                        "package.python-is-python3",
                        "env.PIP_BREAK_SYSTEM_PACKAGES")
                .doesNotContain("python.version");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "pyproject.toml | [project]~requires-python = '>=3.13' | >=3.13",
                "pyproject.toml | [tool.poetry.dependencies]~python = '^3.13' | ^3.13",
                "setup.cfg | [options]~python_requires =~  >=3.13,~  <4 | >=3.13,<4",
                ".python-version | # ours~3.13~3.12 | ==3.13.*",
                ".python-version | 3.11.4 | ==3.11.*,>=3.11.4",
            })
    void eachPlaceThatNamesAPythonIsRead(String file, String text, String asked)
            throws IOException {
        c.write("requirements.txt", "").write(file, text.replace('~', '\n'));

        Finding python = c.one("python.version");

        assertThat(python.value()).as("what is looked up").isEqualTo(asked);
        assertThat(python.file()).as("where it stands").isEqualTo(file);
        assertThat(python.line()).as("its line").isPositive();
    }

    /** Harm prevented: an older patch than the one pinned, though the series is the same. */
    @Test
    void ubuntusPythonServesAPinnedPatchOnlyWhenItIsNoNewerOne() throws IOException {
        c.write("requirements.txt", "").write(".python-version", "3.12.1\n");
        assertThat(c.keys()).as("3.12.3 is newer").contains("package.python3");

        c.write(".python-version", "3.12.9\n");
        assertThat(c.one("python.version").note())
                .as("said that another patch than the pinned one comes")
                .contains("3.12.9", "a newer patch");
    }

    /**
     * Harm prevented: uv stops in the task on a patch the image cannot hold, and nothing said so.
     */
    @Test
    void aPatchPinnedForUvIsNamedAsUvTakesNoOther() throws IOException {
        c.write("uv.lock", "").write("requirements.txt", "").write(".python-version", "3.13\n");
        assertThat(c.leftOutAt(".python-version")).as("a series is no patch").isEmpty();

        c.write(".python-version", "3.13.2\n");
        assertThat(c.leftOutAt(".python-version"))
                .as("at its line, with what helps")
                .singleElement()
                .satisfies(one -> assertThat(one.note()).contains("UV_PYTHON"))
                .satisfies(one -> assertThat(one.line()).isEqualTo(1));
    }

    @Test
    void aPythonIsNeverNewerThanTheClassifiersName() throws IOException {
        c.write(
                "pyproject.toml",
                """
                [project]
                requires-python = ">=3.13"
                classifiers = ["Programming Language :: Python :: 3.9",
                  "Programming Language :: Python :: 3.14",
                  "Programming Language :: Python :: 3.13"]
                """);

        assertThat(c.one("python.version").value())
                .as("the newest classifier bounds the range")
                .isEqualTo(">=3.13,<=3.14.*");
    }

    /** Harm prevented: stale classifiers leave a project without any Python. */
    @Test
    void classifiersOlderThanWhatIsRequiredBoundNothing() throws IOException {
        c.write(
                "pyproject.toml",
                """
                [project]
                requires-python = ">=3.14"
                classifiers = ["Programming Language :: Python :: 3.13"]
                """);

        assertThat(c.one("python.version").value()).as("only what is required").isEqualTo(">=3.14");
    }

    @Test
    void dependencyGroupsWithoutUvNeedANewerPipThanUbuntus() throws IOException {
        String project = "[dependency-groups]\ntest = [\"pytest\"]\n";
        c.write("pyproject.toml", project);

        assertThat(c.one("python.version").note()).as("why not Ubuntu's").contains("pip 25.1");
        assertThat(c.one("python.version").line()).as("where the groups stand").isEqualTo(1);

        c.write("pyproject.toml", project + "[tool.uv]\n");
        assertThat(c.keys()).as("uv installs the groups itself").contains("package.python3");
    }

    @Test
    void theWorkflowsPythonDecidesWhereNoFileNamesOne() throws IOException {
        c.write("requirements.txt", "").write(".github/workflows/ci.yml", workflow("3.9", "3.11"));

        Finding python = c.one("python.version");

        assertThat(python.value()).as("the newest it is tested with").isEqualTo("==3.11.*");
        assertThat(python.file()).as("the workflow").isEqualTo(".github/workflows/ci.yml");

        c.write(".github/workflows/ci.yml", workflow("3.11", "3.12", "3.15"));
        assertThat(c.keys()).as("Ubuntu's is among them").contains("package.python3");
    }

    @Test
    void theWorkflowsPythonBoundsARangeWithoutClassifiers() throws IOException {
        c.write("pyproject.toml", "[project]\nrequires-python = \">=3.13\"\n")
                .write(".github/workflows/ci.yml", workflow("3.13", "3.14", "3.x", "pypy-3.11"));

        assertThat(c.one("python.version").value()).as("tested up to").isEqualTo(">=3.13,<=3.14.*");
    }

    @Test
    void aPythonInAFormThatIsNotReadIsUnknownAtItsLine() throws IOException {
        c.write(
                "pyproject.toml",
                "[tool.poetry.dependencies]\nrequests = \"*\"\npython = \"^3.9 || ^3.13\"\n");

        Finding unknown = c.one("python.asked");

        assertThat(unknown.unknown()).as("never guessed").isTrue();
        assertThat(unknown.line()).as("its line").isEqualTo(3);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "~=3.12 | 3.15.0 | true",
                "~=3.12.1 | 3.13.0 | false",
                "^3.9 | 3.15.0 | true",
                "~3.9 | 3.10.0 | false",
                ">=3.9, !=3.12.* | 3.12.3 | false",
                "<3.13 | 3.13.0 | false",
                "<=3.13.* | 3.13.9 | true",
                "* | 3.13.9 | true",
            })
    void specifiersAreReadAsTheirToolsReadThem(String range, String version, boolean allowed) {
        assertThat(VersionRange.of(range).allows(VersionRange.numbers(version)))
                .as("%s allows %s", range, version)
                .isEqualTo(allowed);
    }

    private static String workflow(String... versions) {
        return """
               jobs:
                 test:
                   strategy:
                     matrix:
                       python: %s
                   steps:
                     - uses: actions/setup-python@v6
                       with:
                         python-version: ${{ matrix.python }}
               """
                .formatted(List.of(versions).stream().map(v -> "\"" + v + "\"").toList());
    }

    /**
     * Harm prevented: a project gets a Python it does not say it runs on, as if it said nothing.
     */
    @Test
    void theClassifiersDecideWhereNothingElseNamesAPython() throws IOException {
        String project =
                """
                [project]
                name = "a"
                classifiers = [
                  "Programming Language :: Python :: 3.9",
                  "Programming Language :: Python :: 3.11",
                %s]
                """;
        c.write("pyproject.toml", project.formatted(""));

        Finding python = c.one("python.version");

        assertThat(python.value()).as("the newest they name").isEqualTo("==3.11.*");
        assertThat(python.line()).as("its own line").isEqualTo(5);
        assertThat(python.note()).as("who says so").contains("the classifiers name 3.11");

        c.write(
                "pyproject.toml",
                project.formatted(
                        """
                          "Programming Language :: Python :: 3.12",
                          "Programming Language :: Python :: 3.14",
                        """));
        assertThat(c.one("package.python3").note())
                .as("Ubuntu's is among them")
                .contains("the classifiers name 3.12");
    }
}
