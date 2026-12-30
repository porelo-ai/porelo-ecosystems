package org.fuin.porelo.ecosystem.pip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: a task without the program's window, or one a library makes a person pay for. */
class WhichViewIsProposedTest {
    private static final String TK = "import tkinter as tk\n\nroot = tk.Tk()\n";
    private static final String IS_RUN = "if __name__ == '__main__':\n    pass\n";
    private static final String STARTED = "[project]\nscripts = { a = \"a.main:run\" }\n";
    private static final String GTK =
            "[project]\nscripts = { a = \"a:run\" }\ndependencies = [\"PyGObject>=3\"]\n";
    private static final String IMPORTS_GTK =
            "import gi\nfrom gi.repository import (\n    Adw, Gtk\n)\n";
    private static final String FLASK = "from flask import Flask\napp = Flask(__name__)\n";

    @TempDir Path root;
    private Checkout c;

    @BeforeEach
    void checkout() throws IOException {
        c = new Checkout(root);
    }

    @Test
    void aLibraryWithAnOptionalTkWindowProposesNoView() throws IOException {
        c.write("pyproject.toml", STARTED)
                .write("a/main.py", "def run():\n    pass\n")
                .write("a/gui.py", TK + "if __name__ == '__main__':\n    root.mainloop()\n");

        assertThat(views()).as("the window is not what the start script opens").isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"a/main.py", "src/a/main.py", "a/main/__init__.py"})
    void aTkProgramOpensAWindowInTheModuleItsStartScriptNames(String module) throws IOException {
        c.write("pyproject.toml", STARTED).write(module, TK);

        assertThat(views()).containsExactly("false " + module + ":3");
    }

    @Test
    void aSubclassOfTksWindowIsOneAndAnImportAloneOrACommentIsNot() throws IOException {
        c.write("pyproject.toml", STARTED)
                .write("a/main.py", "from tkinter import Tk\n# Tk()\ndef Tk(a): pass\n");

        assertThat(views()).isEmpty();

        c.write("a/main.py", "from tkinter import Tk\nclass App(Tk):\n    pass\n");

        assertThat(views()).containsExactly("false a/main.py:2");
    }

    @Test
    void anUnpackagedTkScriptOpensAWindow() throws IOException {
        String script = TK + "if __name__ == '__main__':\n    root.mainloop()\n";
        c.write("requirements.txt", "pillow\n")
                .write("tests/show.py", script)
                .write("venv/lib/show.py", script)
                .write("lib.py", TK);

        assertThat(views()).as("a test, another's, and one that is not run").isEmpty();

        c.write("tools/show.py", script);

        assertThat(views()).containsExactly("false tools/show.py:3");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "[project]\ndependencies = [\n \"%s>=1\"]\nscripts = { a = \"a:b\" }",
                "[tool.poetry.scripts]\na = \"a:b\"\n[tool.poetry.dependencies]\n%s = \"1\""
            })
    void aProgramsLibraryDecidesAndALibrarysDoesNot(String project) throws IOException {
        for (String window : List.of("PyQt5", "PySide6", "wxPython")) {
            c.write("pyproject.toml", project.formatted(window));

            assertThat(views()).as(window).hasSize(1).first().asString().startsWith("false pyproj");
        }
        for (String pages : List.of("streamlit", "gradio", "dash", "nicegui")) {
            c.write("pyproject.toml", project.formatted(pages));

            assertThat(views()).as(pages).hasSize(1).first().asString().startsWith("true pyproj");

            c.write(
                    "pyproject.toml",
                    project.formatted(pages).replace("scripts", "other") + "\n[build-system]\n");

            assertThat(views()).as("%s in a library", pages).isEmpty();
        }
    }

    @Test
    void whatIsOptionalOrOnlyForDevelopmentIsNoSign() throws IOException {
        c.write(
                        "pyproject.toml",
                        """
                        [project]
                        scripts = { a = "a:b" }
                        dependencies = ["pyqtgraph", "PyQt5; sys_platform == 'win32'"]
                        [project.optional-dependencies]
                        gui = ["PyQt6"]
                        [dependency-groups]
                        dev = ["streamlit"]
                        [tool.poetry.dependencies]
                        PySide6 = { version = "6", optional = true }
                        """)
                .write("requirements-dev.txt", "gradio\n");

        assertThat(views()).isEmpty();
    }

    @Test
    void anUnpackagedProjectsRequirementsFileCounts() throws IOException {
        c.write("requirements.txt", "# why\nnumpy\nstreamlit==1.60  # pages\n");

        assertThat(views()).containsExactly("true requirements.txt:3");
    }

    @Test
    void aStartScriptDeclaredToOpenAWindowIsASignOfItsOwn() throws IOException {
        c.write("pyproject.toml", "[project.gui-scripts]\na = \"a:b\"\n");

        assertThat(views()).containsExactly("false pyproject.toml:2");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "setup(\n entry_points={\n  'gui_scripts': [ # ]\n   'a = a:b'\n  ]})",
                "setup(entry_points='''\n\n[gui_scripts]\na = a:b\n''')"
            })
    void aWindowDeclaredInSetupPyIsReadAsText(String script) throws IOException {
        c.write("setup.py", script);

        assertThat(views()).containsExactly("false setup.py:4");
    }

    @Test
    void aWindowDeclaredInSetupCfgCountsUnlessItIsOptionalOrATests() throws IOException {
        String head = "[options.entry_points]\ngui_scripts =\n";
        c.write("setup.cfg", head + "    a = a:b [gui]\n    c = a.tests.show:main\n");

        assertThat(views()).isEmpty();

        c.write("setup.cfg", head + "    a = a:b\n");

        assertThat(views()).containsExactly("false setup.cfg:3");
    }

    @Test
    void setupPysLibrariesCount() throws IOException {
        c.write(
                "setup.py",
                "setup(\n install_requires=[\n  'PyQt5'],\n entry_points={'console_scripts': ['a=a:b']})");

        assertThat(views()).containsExactly("false setup.py:3");
    }

    @ParameterizedTest
    @CsvSource({
        "setup.py, 'setup(install_requires=[\"wxPython\"], scripts=[\"%s\"])'",
        "setup.cfg, '[options]\ninstall_requires = wxPython\nscripts = %s\n'"
    })
    void aScriptInstalledAsItIsStartsAProgramToo(String file, String text) throws IOException {
        c.write(file, text.replace("\\n", "\n").formatted("examples/show"));

        assertThat(views()).as("an example").isEmpty();

        c.write(file, text.replace("\\n", "\n").formatted("bin/a-b"));

        assertThat(views()).hasSize(1).first().asString().startsWith("false " + file);
    }

    @Test
    void aProjectNothingPacksIsAProgram() throws IOException {
        String project = "[project]\nname = \"a\"\ndependencies = [\"streamlit\"]\n";
        for (String packs : List.of("[build-system]\nrequires = []", "[tool.uv]\npackage = true")) {
            c.write("pyproject.toml", project + packs);

            assertThat(views()).as("a library: %s", packs).isEmpty();
        }

        c.write("pyproject.toml", project + "[tool.uv]\npackage = false");

        assertThat(views()).containsExactly("true pyproject.toml:3");
    }

    @Test
    void aFrameworkFromBesideTheCheckoutIsOneTheProgramUses() throws IOException {
        c.write(
                "pyproject.toml",
                "[project]\ndependencies = [\"nicegui\"]\n"
                        + "[tool.uv.sources]\nnicegui = { path = \"../nicegui\" }\n");

        assertThat(views()).containsExactly("true pyproject.toml:2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"path = \"lib\"", "workspace = true"})
    void aFrameworkFromItsOwnCheckoutProposesNoView(String source) throws IOException {
        c.write(
                "pyproject.toml",
                "[project]\ndependencies = [\"NiceGUI\"]\n[tool.uv.sources]\nnicegui = { "
                        + source
                        + " }\n");

        assertThat(views()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "class App(Gtk.Application):\n    pass",
                "class App(\n    Gtk.Application,\n):\n    pass",
                "app = Adw.Application(application_id='a.b')",
                "app = Gtk.Application.new('a.b', 0)",
                "Gtk.main()"
            })
    void aGtkProgramWithAnOrdinaryStartScriptOpensAWindow(String made) throws IOException {
        c.write("pyproject.toml", GTK).write("a/ui/app.py", IMPORTS_GTK + made + "\n");

        assertThat(views()).containsExactly("false a/ui/app.py:5");
    }

    @Test
    void gtkCodeInALibraryProposesNoView() throws IOException {
        String window = IMPORTS_GTK + "Gtk.main()\n";
        c.write("pyproject.toml", GTK).write("a/sound.py", "from gi.repository import Gst\n");

        assertThat(views()).as("for sound alone").isEmpty();

        c.write("a/sound.py", IMPORTS_GTK + "# Gtk.main()\nGtk.main_quit()\n");

        assertThat(views()).as("nothing that makes the program").isEmpty();

        c.write("a/sound.py", "Gtk = Fake()\nGtk.main()\n");

        assertThat(views()).as("a stand-in for GTK").isEmpty();

        c.write("a/sound.py", window).write("pyproject.toml", GTK.replace("PyGObject", "numpy"));

        assertThat(views()).as("a helper for whoever has GTK").isEmpty();

        c.write("pyproject.toml", GTK.replace("scripts", "other") + "[build-system]\n");

        assertThat(views()).as("nothing starts it").isEmpty();
    }

    @Test
    void aDjangoSiteNeedsABrowserAndAnAddOnDoesNot() throws IOException {
        String manage = "from django.core.management import execute_from_command_line\n";
        c.write("setup.py", "setup(install_requires=['django'])")
                .write("addon/templates/a.html", "")
                .write("example_project/manage.py", manage);

        assertThat(views()).as("an add-on with its example").isEmpty();

        c.write("site/manage.py", manage);

        assertThat(views()).containsExactly("true site/manage.py:0");
    }

    @Test
    void aFlaskProgramNeedsABrowserOnlyWithTemplates() throws IOException {
        c.write("setup.py", "").write("a/core.py", FLASK).write("tests/templates/a.html", "");

        assertThat(views()).as("an API").isEmpty();

        c.write("a/templates/a.html", "");

        assertThat(views()).containsExactly("true a/core.py:2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"app = Flask(__name__)", "def make():\n    return Flask(__name__)"})
    void aFlaskProgramIsNamedByTheLineThatMakesIt(String made) throws IOException {
        c.write("setup.py", "")
                .write("a/core.py", "from flask import Flask\n\n\n" + made + "\n")
                .write("a/templates/a.html", "");

        assertThat(views()).containsExactly("true a/core.py:" + (3 + made.lines().count()));
    }

    @Test
    void sourcesOfBlankLinesAreReadInNoTime() throws IOException {
        String blank = "\n".repeat(400_000);
        c.write("requirements.txt", "")
                .write("a.py", IS_RUN + blank)
                .write("b.py", IS_RUN + TK + blank);

        assertTimeoutPreemptively(
                Duration.ofSeconds(10), () -> assertThat(views()).containsExactly("false b.py:5"));
    }

    @Test
    void aFlaskAddOnProposesNoView() throws IOException {
        c.write("setup.py", "setup(install_requires=['flask'])")
                .write("a/core.py", "from flask import current_app\n")
                .write("a/templates/a.html", "");

        assertThat(views()).isEmpty();
    }

    @Test
    void pagesWinOverAWindow() throws IOException {
        c.write("requirements.txt", "PyQt6\ngradio\n");

        assertThat(views()).containsExactly("true requirements.txt:2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"[project", "[project]\nscripts = 1\ndependencies = \"a\"\n"})
    void aBrokenProjectFileProposesNoView(String project) throws IOException {
        c.write("pyproject.toml", project)
                .write("setup.py", "setup(entry_points={'gui_scripts': ['a = a:b'")
                .write("setup.cfg", "[options.entry_points\ngui_scripts = a = a:b");

        assertThat(views()).isEmpty();
    }

    private List<String> views() {
        return c.detect().findings().stream()
                .filter(one -> one.part() == Finding.Part.VIEW)
                .map(one -> one.value() + " " + one.file() + ":" + one.line())
                .toList();
    }
}
