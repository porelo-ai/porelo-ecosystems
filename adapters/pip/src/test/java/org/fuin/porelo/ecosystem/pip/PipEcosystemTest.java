package org.fuin.porelo.ecosystem.pip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.fuin.porelo.ecosystem.api.EcosystemContracts;
import org.fuin.porelo.ecosystem.api.EcosystemRefused;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: Porelo refuses the adapter, or asks it about a checkout that is not its own. */
class PipEcosystemTest {
    @TempDir Path root;
    private Checkout c;

    @BeforeEach
    void checkout() throws IOException {
        c = new Checkout(root);
    }

    @Test
    void itDescribesTheBuildToolServiceAndOffersNoCredential() {
        assertThat(new PipEcosystem().describe().checked(EcosystemContracts.KNOWN).asMap())
                .as("what Porelo reads before it calls the adapter")
                .isEqualTo(
                        Map.of(
                                "adapter",
                                "pip",
                                "services",
                                List.of(
                                        Map.of(
                                                "name",
                                                "build-tool",
                                                "contract",
                                                "Ecosystem",
                                                "version",
                                                "5.0",
                                                "functions",
                                                List.of("detect", "configure", "resolve"),
                                                "credentialKinds",
                                                List.of("basic", "header")))));
    }

    @Test
    void aDirectoryWithoutAPythonProjectIsNotRecognized() throws IOException {
        c.write("README.md", "").write("Pipfile.txt", "").write("docs/requirements.txt", "");

        assertThatThrownBy(c::detect)
                .as("the contract tells this apart from an empty answer")
                .isInstanceOfSatisfying(
                        EcosystemRefused.class,
                        e ->
                                assertThat(e.reason())
                                        .isEqualTo(EcosystemRefused.Reason.NOT_RECOGNIZED));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "pyproject.toml",
                "setup.cfg",
                "setup.py",
                "requirements.txt",
                "requirements-dev.txt"
            })
    void eachFilePipInstallsFromMakesItAPythonProject(String name) throws IOException {
        c.write(name, "");

        assertThat(c.keys())
                .as("a Python and its index")
                .contains("package.python3", "host.pypi.org");
    }

    /** Harm prevented: the executable is compared by a checkout neither side can read. */
    @Test
    void theCheckoutTheExecutableIsComparedByIsRead() throws IOException {
        Checkout.assertEachReaderRead(Checkout.forEachReader(root).detect());
    }
}
