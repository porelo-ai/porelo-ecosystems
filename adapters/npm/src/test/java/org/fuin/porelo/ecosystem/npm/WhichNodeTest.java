package org.fuin.porelo.ecosystem.npm;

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

/** Harm prevented: a project is built with a Node it does not run on. */
class WhichNodeTest {
    @TempDir Path root;
    private Fixture f;

    @BeforeEach
    void folders() throws IOException {
        f = new Fixture(root);
    }

    private void isAsked(String value, String file, int line) {
        Finding node = f.found(NodeNeed.KEY);
        assertThat(node.value()).as("the Node asked").isEqualTo(value);
        assertThat(node.file()).as("the file that asks").isEqualTo(file);
        assertThat(node.line()).as("its line").isEqualTo(line);
        assertThat(f.found("package.libatomic1").file())
                .as("its library stands where it does")
                .isEqualTo(file);
    }

    @Test
    void theFirstPlaceThatNamesOneCounts() throws IOException {
        f.write("package.json", "{}");
        isAsked("lts/*", "", 0);

        f.write("package.json", "{\n\t\"engines\": {\"node\": \">=18\"}\n}");
        isAsked(">=18", "package.json", 2);

        f.write(".github/workflows/ci.yml", Fixture.WORKFLOW);
        isAsked("22.x || 20", ".github/workflows/ci.yml", 5);

        f.write(
                "package.json",
                "{\"engines\": {\"node\": \">=18\"},\n\"devEngines\": {\"runtime\": ["
                        + "{\"name\": \"bun\", \"version\": \"1\"},\n"
                        + "{\"name\": \"node\", \"version\": \"^24.1\"}]}}");
        isAsked("^24.1", "package.json", 3);

        f.write(
                "package.json",
                "{\"volta\": {\"node\": \"20.1.0\"},"
                        + "\"devEngines\": {\"runtime\": {\"name\": \"node\", \"version\": \"24\"}}}");
        isAsked("20.1.0", "package.json", 1);

        f.write(".node-version", "v21.0.0");
        isAsked("v21.0.0", ".node-version", 1);

        f.write(".nvmrc", "# ours\n\nlts/Krypton # the line\n");
        isAsked("lts/krypton", ".nvmrc", 3);
    }

    @ParameterizedTest
    @CsvSource({"^20.19.0 || >=26, 20", "<20, 16", ">=30, >=30", "nonsense, 22.x || 20 || 16"})
    void aWorkflowsNodeCountsOnlyWhereTheSupportedRangeTakesIt(String engines, String asked)
            throws IOException {
        f.write("package.json", "{\"engines\": {\"node\": \"" + engines + "\"}}")
                .write(".github/workflows/ci.yml", Fixture.WORKFLOW);

        assertThat(f.found(NodeNeed.KEY).value()).isEqualTo(asked);
    }

    @ParameterizedTest
    @ValueSource(strings = {"${NODE}", "lts/-1", "system", "20 or so"})
    void whatIsNoVersionIsUnknownAtItsLine(String written) throws IOException {
        f.write("package.json", "{}").write(".nvmrc", written);

        Finding node = f.found(NodeNeed.KEY);

        assertThat(node.unknown()).as("never guessed").isTrue();
        assertThat(node.file()).isEqualTo(".nvmrc");
    }

    /** Harm prevented: one version written in several ways stands in the draft several times. */
    @Test
    void aVersionWrittenInSeveralWaysIsAskedOnceAsItStandsFirst() throws IOException {
        f.write("package.json", "{}")
                .write(
                        ".github/workflows/ci.yml",
                        Fixture.WORKFLOW.replace("16, 22.x, 20", "20, v22, 22.x, 22, 20.x"));

        isAsked("v22 || 20", ".github/workflows/ci.yml", 5);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            textBlock =
                    """
                    node = "26.15.1"                                   | 26.15.1
                    node = { version = "24", postinstall = "x" }       | 24
                    node = ["22.1", "20"]                              | 22.1
                    node = [{ version = "22" }, "20"]                  | 22
                    node = "lts"                                       | lts/*
                    node = "lts-krypton"                               | lts/krypton
                    node = "latest"                                    | latest
                    nodejs = "26.15.1"                                 | 26.15.1
                    """)
    void aMiseTomlNamesTheNodeAtItsLine(String tool, String asked) throws IOException {
        f.write("package.json", "{\"volta\": {\"node\": \"20.1.0\"}}")
                .write("mise.toml", "[env]\nA = \"1\"\n[tools]\npnpm = \"10\"\n" + tool + "\n");

        isAsked(asked, "mise.toml", 5);
    }

    @Test
    void aMiseTomlsOwnTableNamesTheNodeAtItsVersion() throws IOException {
        f.write("package.json", "{}").write("mise.toml", "[tools.node]\nversion = \"24.1\"\n");

        isAsked("24.1", "mise.toml", 2);
    }

    @Test
    void theHiddenMiseTomlCountsFirstAndTheOtherOnlyWhereThatNamesNoNode() throws IOException {
        f.write("package.json", "{}")
                .write("mise.toml", "[tools]\nnode = \"24\"\n")
                .write(".mise.toml", "[tools]\n\nnode = \"26\"\n");
        isAsked("26", ".mise.toml", 3);

        f.write(".mise.toml", "[tools]\npython = \"3\"\n");
        isAsked("24", "mise.toml", 2);

        f.write(".node-version", "22");
        isAsked("22", ".node-version", 1);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            textBlock =
                    """
                    node = "{{env.NODE}}"  | 2
                    node = "sub-1:lts"     | 2
                    node = ""              | 2
                    node = []              | 2
                    node = { path = "x" }  | 2
                    pnpm =                 | 2
                    """)
    void aMiseTomlThatCannotBeReadLeavesTheNodeUnknownAtItsLine(String tool, int line)
            throws IOException {
        f.write("package.json", "{}").write("mise.toml", "[tools]\n" + tool + "\n");

        Finding node = f.found(NodeNeed.KEY);

        assertThat(node.unknown()).as("never guessed").isTrue();
        assertThat(node.file()).as("its file").isEqualTo("mise.toml");
        assertThat(node.line()).as("its line").isEqualTo(line);
    }

    @Test
    void theFirstOfSeveralLinesOfAMiseTomlIsNamedAtItsOwn() throws IOException {
        f.write("package.json", "{}")
                .write("mise.toml", "[tools]\nnode = [\n  # first\n  \"24\",\n  \"22\",\n]\n");

        isAsked("24", "mise.toml", 4);
    }
}
