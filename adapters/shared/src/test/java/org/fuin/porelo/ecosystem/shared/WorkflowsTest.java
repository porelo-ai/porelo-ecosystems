package org.fuin.porelo.ecosystem.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Harm prevented: the task gets another version of a tool than the project's own build uses. */
class WorkflowsTest {
    @TempDir private Path checkout;

    private void workflow(String name, String text) throws IOException {
        Files.createDirectories(checkout.resolve(Workflows.FOLDER));
        Files.writeString(checkout.resolve(Workflows.FOLDER).resolve(name), text);
    }

    @Test
    void whatStepsHandToAnActionIsReadPlainAndByTheMatrix() throws IOException {
        workflow(
                "a.yml",
                """
                jobs:
                  plain:
                    steps:
                      - uses: actions/setup-python@v6
                        with:
                          python-version: 3.10
                      - uses: Actions/Setup-Python@v6
                        with:
                          python-version: |
                            3.11
                            3.12
                  matrix:
                    strategy:
                      matrix:
                        python: ["3.13", 3.14]
                        include:
                          - python: "3.15"
                          - os: windows
                    steps:
                      - uses: actions/setup-python@v6
                        with:
                          python-version: ${{ matrix.python }}
                      - uses: actions/setup-python-other@v6
                        with:
                          python-version: "9"
                      - uses: actions/setup-python@v6
                        with:
                          python-version: ${{ inputs.python }}
                      - uses: actions/setup-python@v6
                        with:
                          python-version: null
                """);

        assertThat(Workflows.inputs(checkout, "actions/setup-python", "python-version"))
                .as("as written, never as a number, each at its line")
                .extracting(Workflows.Input::value, input -> input.place().line())
                .containsExactly(
                        tuple("3.10", 6),
                        tuple("3.11", 10),
                        tuple("3.12", 11),
                        tuple("3.13", 15),
                        tuple("3.14", 15),
                        tuple("3.15", 17));
    }

    @Test
    void aBrokenWorkflowCostsOnlyItself() throws IOException {
        workflow("a.yml", "jobs: [");
        workflow(
                "b.yaml",
                "jobs: {j: {steps: [{uses: actions/setup-node@v6, with: {node-version: 22}}]}}");

        assertThat(Workflows.inputs(checkout, "actions/setup-node", "node-version"))
                .as("the other workflow still says its version")
                .extracting(Workflows.Input::value)
                .containsExactly("22");
    }

    @Test
    void aLinkOutOfTheCheckoutIsNotRead(@TempDir Path outside) throws IOException {
        Path other =
                Files.writeString(
                        outside.resolve("w.yml"),
                        "jobs: {j: {steps: [{uses: actions/setup-node@v6, with: {node-version: 22}}]}}");
        Files.createDirectories(checkout.resolve(Workflows.FOLDER));
        Files.createSymbolicLink(checkout.resolve(Workflows.FOLDER).resolve("w.yml"), other);

        assertThat(Workflows.inputs(checkout, "actions/setup-node", "node-version"))
                .as("what another folder's file says is not this project's")
                .isEmpty();
    }

    @Test
    void aWorkflowThatCannotBeReadIsAFailureNamingIt() throws IOException {
        workflow("bad.yml", "jobs: [");
        workflow("good.yml", "jobs: {}");
        workflow("large.yml", "#".repeat(BoundedFile.BY_HAND + 1));

        assertThat(Workflows.unread(checkout))
                .extracting(one -> one.place().file(), Unplaced::failure)
                .containsExactly(
                        tuple(".github/workflows/bad.yml", true),
                        tuple(".github/workflows/large.yml", true));
    }
}
