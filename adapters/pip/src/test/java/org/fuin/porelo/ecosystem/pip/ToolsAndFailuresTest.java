package org.fuin.porelo.ecosystem.pip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.ProjectKind;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.api.ToolAsk;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.fuin.porelo.ecosystem.shared.Tools;
import org.fuin.porelo.ecosystem.shared.VendorFetch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Harm prevented: a person starts with a tool missing or another than asked, and is not told. */
class ToolsAndFailuresTest {
    private static final String SUMS =
            """
            %1$s  cpython-3.13.9+20261215-x86_64-unknown-linux-gnu-install_only_stripped.tar.gz
            %1$s  cpython-3.13.9+20261215-aarch64-unknown-linux-gnu-install_only_stripped.tar.gz
            """
                    .formatted("a".repeat(64));
    private static final VendorFetch OFFLINE =
            (route, uri) -> {
                throw new IOException("offline");
            };
    private static final VendorFetch VENDORS =
            (route, uri) -> {
                if (uri.toString().endsWith("/SHA256SUMS")) {
                    return SUMS;
                }
                throw new IOException("nothing at " + uri);
            };

    @TempDir Path root;
    private Checkout c;

    @BeforeEach
    void checkout() throws IOException {
        c = new Checkout(root);
    }

    private List<Tool> resolved(VendorFetch vendors) {
        Detection before = c.detect();
        return new ToolResolver(vendors).resolve(before.findings(), before.tools()).tools();
    }

    private Tool python() {
        return c.detect().tools().stream()
                .filter(one -> one.key().equals("python"))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void ubuntusPythonIsKnownBeforeAnyLookup() throws IOException {
        c.write("pyproject.toml", "[project]\nrequires-python = \">= 3.10\"\n");

        assertThat(c.detect().kind()).isEqualTo(new ProjectKind("python", "Python"));
        assertThat(python())
                .extracting(Tool::version, Tool::failure, Tool::findings)
                .containsExactly(
                        "3.12",
                        "",
                        List.of(
                                "package.python3",
                                "package.python3-pip",
                                "package.python3-venv",
                                "package.python-is-python3"));
        assertThat(python().asks())
                .extracting(ToolAsk::value, ToolAsk::line)
                .containsExactly(tuple(">= 3.10", 2));
        assertThat(resolved(OFFLINE)).as("nothing left to look up").containsExactly(python());
    }

    @Test
    void anotherPatchThanTheOneAskedIsAFailure() throws IOException {
        c.write("requirements.txt", "").write(".python-version", "3.12.1\n");

        assertThat(python())
                .satisfies(one -> assertThat(one.version()).isEqualTo("3.12"))
                .satisfies(one -> assertThat(one.failure()).startsWith("3.12.1 is asked"));
    }

    @Test
    void aFetchedPythonKeepsWhatWasAskedAndSaysWhereItDiffers() throws IOException {
        c.write("requirements.txt", "").write(".python-version", "3.13.2\n");
        assertThat(python().failure()).isEqualTo(Tools.NOT_LOOKED_UP);

        assertThat(resolved(VENDORS))
                .singleElement()
                .satisfies(one -> assertThat(one.version()).isEqualTo("3.13.9"))
                .satisfies(one -> assertThat(one.failure()).startsWith("3.13.2 is asked"))
                .satisfies(one -> assertThat(one.findings()).contains("run.1-python"))
                .satisfies(
                        one ->
                                assertThat(one.asks())
                                        .extracting(ToolAsk::value)
                                        .containsExactly("3.13.2"));

        c.write(".python-version", "3.13\n");
        assertThat(resolved(VENDORS))
                .singleElement()
                .extracting(Tool::version, Tool::failure)
                .containsExactly("3.13.9", "");
    }

    @Test
    void aVendorWithoutAnAnswerIsAFailureOfEachTool() throws IOException {
        c.write(
                "pyproject.toml",
                "[project]\nrequires-python = \">=3.13\"\n[tool.uv]\nrequired-version = \">=0.9\"\n");

        assertThat(resolved(OFFLINE))
                .extracting(Tool::key)
                .containsExactlyInAnyOrder("uv", "python");
        assertThat(resolved(OFFLINE))
                .allSatisfy(one -> assertThat(one.failure()).contains("was asked", "offline"))
                .allSatisfy(one -> assertThat(one.version()).isEmpty())
                .allSatisfy(one -> assertThat(one.asks()).hasSize(1));
    }

    @Test
    void aVersionNobodyReadsIsAFailureThoughUbuntusIsThere() throws IOException {
        c.write("requirements.txt", "").write(".python-version", "pypy3.10\n");

        assertThat(python())
                .satisfies(one -> assertThat(one.version()).isEqualTo("3.12"))
                .satisfies(one -> assertThat(one.failure()).contains(".python-version"))
                .satisfies(
                        one ->
                                assertThat(one.asks())
                                        .extracting(ToolAsk::value)
                                        .containsExactly("pypy3.10"));
    }

    @Test
    void anUnreadFileIsAFailureAndAToolTheProjectInstallsItselfARemark() throws IOException {
        c.write("pyproject.toml", "[project\n");
        assertThat(c.detect().unplaced()).extracting(Unplaced::failure).containsExactly(true);

        c.write("pyproject.toml", "[tool.poetry]\nname = \"a\"\n");
        assertThat(c.detect().unplaced())
                .singleElement()
                .satisfies(one -> assertThat(one.note()).contains("not in the image"))
                .satisfies(one -> assertThat(one.failure()).isFalse());
    }

    @Test
    void eachWorkflowThatSetsUpAPythonAsksForItAndAnotherSeriesIsNoFailure() throws IOException {
        c.write("requirements.txt", "")
                .write(
                        ".github/workflows/ci.yml",
                        """
                        jobs:
                          test:
                            strategy: {matrix: {python: ["3.11.4", "3.12", "3.13"]}}
                            steps:
                              - uses: actions/setup-python@v5
                                with: {python-version: "${{ matrix.python }}"}
                        """);

        assertThat(c.detect().tools().getFirst())
                .satisfies(one -> assertThat(one.version()).isEqualTo("3.12"))
                .satisfies(one -> assertThat(one.failure()).isEmpty())
                .satisfies(
                        one ->
                                assertThat(one.asks())
                                        .extracting(ToolAsk::value)
                                        .containsExactlyInAnyOrder("3.11.4", "3.12", "3.13"));
    }

    @Test
    void anUnreadWorkflowIsAFailure() throws IOException {
        c.write("requirements.txt", "").write(".github/workflows/ci.yml", "jobs: [");

        assertThat(c.detect().unplaced())
                .extracting(Unplaced::file, Unplaced::failure)
                .containsExactly(tuple(".github/workflows/ci.yml", true));
    }
}
