package org.fuin.porelo.ecosystem.pip;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Harm prevented: a build stops in the task on a tool nobody installed or named. */
class ProjectToolsTest {
    @TempDir Path root;
    private Checkout c;

    @BeforeEach
    void checkout() throws IOException {
        c = new Checkout(root);
    }

    @Test
    void aMakefileAsksForMakeAndACompilingBackendForACompiler() throws IOException {
        c.write("Makefile", "all:\n")
                .write(
                        "pyproject.toml",
                        "[build-system]\nrequires = [ # why\n\n  \"meson_python>=0.15\",\n  \"Cython\",\n]\n");

        assertThat(c.one("package.make").file()).as("where it is asked").isEqualTo("Makefile");
        assertThat(c.one("package.g++").line()).as("the backend's line").isEqualTo(4);
        assertThat(c.keys())
                .as("Ubuntu's headers for its Python")
                .contains("package.python3-dev")
                .doesNotContain("env.CC");
    }

    /** Harm prevented: a second, older Python comes with the headers of one not used. */
    @Test
    void aFetchedPythonBringsItsOwnHeaders() throws IOException {
        c.write(
                "pyproject.toml",
                "[project]\nrequires-python = \">=3.14\"\n[build-system]\nrequires = [\"cffi\"]\n");

        assertThat(c.keys())
                .as("a compiler, and no headers of Ubuntu's")
                .contains("package.g++")
                .doesNotContain("package.python3-dev");
        assertThat(List.of(c.one("env.CC").value(), c.one("env.CXX").value()))
                .as("the compiler that is there, as this Python names clang")
                .containsExactly("cc", "c++");
    }

    @Test
    void toolsThatAreNotInstalledAreNamedUnlessUvRunsThem() throws IOException {
        c.write("tox.ini", "")
                .write("setup.py", "")
                .write("pyproject.toml", "[project]\nname = \"a\"\n[tool.poetry]\n");

        assertThat(c.leftOutAt("tox.ini")).as("tox").hasSize(1);
        assertThat(c.leftOutAt("pyproject.toml"))
                .as("poetry, by its table")
                .singleElement()
                .satisfies(one -> assertThat(one.line()).isEqualTo(3));
        assertThat(c.leftOutAt("setup.py")).as("a script that is not run").hasSize(1);

        c.write("uv.lock", "");
        assertThat(c.leftOutAt("tox.ini")).as("uv runs it").isEmpty();
        assertThat(c.keys()).as("uv itself").contains("uv.version");
    }
}
