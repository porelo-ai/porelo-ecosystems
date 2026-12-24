package org.fuin.porelo.ecosystem.pip;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: a task asks another index than the person's own pip does. */
class PipSettingsTest {
    @TempDir Path root;
    private Checkout c;

    @BeforeEach
    void checkout() throws IOException {
        c = new Checkout(root).write("requirements.txt", "");
    }

    @Test
    void thePersonsIndexStandsForPypiAndTheMachinesDoesNotCount() throws IOException {
        c.pipConf(
                        """
                        [global]
                        index_url: https://mine.example.org/simple
                        extra-index-url =
                            https://one.example.org/simple
                            # not this one
                            https://two.example.org:8443/simple
                        """)
                .write(c.machine, "[global]\nindex-url = https://machine.example.org/simple\n");

        Finding index = c.one("repository.index-simple");

        assertThat(index.value()).as("the person's").isEqualTo("https://mine.example.org/");
        assertThat(index.origin()).as("whose it is").isEqualTo(Finding.Origin.YOURS);
        assertThat(index.file()).as("its file").isEqualTo(".config/pip/pip.conf");
        assertThat(c.one("repository.extra-2-simple").value())
                .as("with its port")
                .isEqualTo("https://two.example.org:8443/");
        assertThat(c.one("repository.extra-2-simple").line()).as("its own line").isEqualTo(6);
        assertThat(c.keys()).as("nothing asks it").doesNotContain("host.pypi.org");
    }

    @Test
    void theInstallSectionWinsOverTheGeneralOneOfAnyFile() throws IOException {
        c.pipConf("[global]\nindex-url = https://general.example.org/simple\n")
                .write(c.machine, "[install]\nindex-url = https://install.example.org/simple\n");

        assertThat(c.one("repository.index-simple").value())
                .as("as pip install weighs them")
                .isEqualTo("https://install.example.org/");
        assertThat(c.one("repository.index-simple").origin())
                .as("whose it is")
                .isEqualTo(Finding.Origin.MACHINE);
    }

    /** Harm prevented: the index answers, and each file beside it is out of the broker's reach. */
    @Test
    void anIndexIsDeclaredWithTheFolderThatHoldsItsFilesToo() throws IOException {
        c.pipConf(
                """
                [global]
                index-url = https://nexus.example.org/repository/pypi/simple/
                extra-index-url = https://files.example.org/whl/cpu
                """);

        assertThat(c.one("repository.index-simple").value())
                .as("the folder above the index")
                .isEqualTo("https://nexus.example.org/repository/pypi/");
        assertThat(c.one("repository.extra-1").value())
                .as("an index of another form as it is")
                .isEqualTo("https://files.example.org/whl/cpu");
    }

    /** Harm prevented: an index is declared that stops the whole first start. */
    @Test
    void anIndexPoreloCannotDeclareIsNamedAtItsLine() throws IOException {
        c.pipConf("[global]\nindex-url = http://plain.example.org/simple\n");

        assertThat(c.keys())
                .as("not declared")
                .doesNotContain("repository.index", "repository.index-simple");
        assertThat(c.leftOutAt(".config/pip/pip.conf"))
                .as("said where it stands")
                .singleElement()
                .satisfies(one -> assertThat(one.line()).isEqualTo(2));
    }

    @Test
    void uvReadsNoPipConfWhichIsSaidAtItsLine() throws IOException {
        c.write("uv.lock", "").pipConf("[global]\nindex-url = https://mine.example.org/simple\n");

        assertThat(c.keys()).as("uv asks pypi.org itself").contains("host.pypi.org");
        assertThat(c.leftOutAt(".config/pip/pip.conf"))
                .as("what uv does not do")
                .singleElement()
                .satisfies(one -> assertThat(one.note()).contains("uv reads no pip.conf"));
    }

    /** Harm prevented: pypi.org answers, and each file it lists is out of reach. */
    @ParameterizedTest
    @ValueSource(strings = {"index-url", "extra-index-url"})
    void anIndexOnPypiItselfKeepsTheHostOfItsFiles(String name) throws IOException {
        c.pipConf(
                """
                [global]
                index-url = https://mine.example.org/simple
                %s = https://pypi.org/simple
                """
                        .formatted(name));

        assertThat(c.keys())
                .as("the index and where it keeps its files")
                .contains("host.pypi.org", "host.files.pythonhosted.org");
    }

    /** Harm prevented: a tool that reads no pip.conf stops on the index it asks. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "poetry.lock | x = 1",
                "pdm.lock | x = 1",
                "pyproject.toml | [tool.pdm]",
                "pyproject.toml | [tool.poetry]",
            })
    void pypiStaysWhereAnotherToolThanPipInstalls(String file, String text) throws IOException {
        c.write(file, text + "\n")
                .pipConf("[global]\nindex-url = https://mine.example.org/simple\n");

        assertThat(c.keys())
                .as("what the tool asks by itself")
                .contains("host.pypi.org", "host.files.pythonhosted.org");
    }
}
