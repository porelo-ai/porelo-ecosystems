package org.fuin.porelo.ecosystem.npm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.File;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.InstalledEcosystem;
import org.fuin.porelo.ecosystem.api.Repository;
import org.fuin.porelo.ecosystem.api.Resolution;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.shared.Tools;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs only with the executable built: what a JVM finds by itself, an image must be told of. */
class NativeExecutableIT {
    @TempDir Path root;

    // As the package installs it, in an adapter directory named for it: Porelo refuses one whose
    // directory names anything else.
    private Path executable() throws IOException {
        Path dir = Files.createDirectories(root.resolve("adapters").resolve(NpmEcosystem.NAME));
        return Files.copy(
                Path.of(System.getProperty("test.native.executable")), dir.resolve("adapter"));
    }

    private Fixture checkout() throws IOException {
        return new Fixture(root)
                .write(
                        "package.json",
                        "{\"engines\": {\"node\": \">=20\"}," + " \"workspaces\": [\"web\"]}")
                .write("web/package.json", "{\"dependencies\": {\"vue\": \"3\"}}")
                .write("web/index.html", "")
                .write(".github/workflows/ci.yml", Fixture.WORKFLOW)
                // An answer with something it can place nowhere, so that crosses the socket too.
                .write("package-lock.json", Fixture.LOCK)
                .write(
                        "pnpm-workspace.yaml",
                        "packages: [web]\nregistries:\n  '@x': https://x.example.org/\n")
                .home(
                        ".npmrc",
                        "@corp:registry=https://registry.example.org/npm/\n"
                                + "//registry.example.org/npm/:_authToken=hunter2-invented\n");
    }

    /** Harm prevented: the adapter works in the tests and fails where it is installed. */
    @Test
    void theExecutableAnswersOverItsSocketAsTheCodeDoes() throws IOException {
        Fixture f = checkout();

        try (InstalledEcosystem adapter = new InstalledEcosystem(executable(), root)) {
            Detection answered = adapter.detect(f.checkout, f.home);

            assertThat(adapter.ecosystem()).as("what it is installed under").isEqualTo("npm");
            assertThat(answered)
                    .as("the same answer as on the JVM")
                    .isEqualTo(new NpmEcosystem().detect(f.checkout, f.home));
            assertThat(answered.unplaced()).as("and what it places nowhere").isNotEmpty();
            assertThat(answered.toString()).doesNotContain("hunter2");
        }
    }

    /**
     * Harm prevented: the installed adapter is refused by Porelo, or is never asked to resolve,
     * while the JVM build describes it rightly.
     */
    @Test
    void theExecutableDescribesTheBuildToolServiceItServes() throws Exception {
        Process described =
                new ProcessBuilder(executable().toString(), "describe")
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start();

        String said =
                new String(described.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                        .strip();

        assertThat(described.waitFor(30, TimeUnit.SECONDS)).as("ends").isTrue();
        assertThat(described.exitValue()).as("describe succeeds").isZero();
        assertThat(said)
                .as("the describe Porelo reads, as the JVM build answers it")
                .isEqualTo(
                        "{\"adapter\":\"npm\",\"services\":[{\"name\":\"build-tool\","
                                + "\"contract\":\"Ecosystem\",\"version\":\"7.0\","
                                + "\"functions\":[\"detect\",\"configure\",\"resolve\"],"
                                + "\"credentialKinds\":[\"basic\",\"header\"]}]}");
    }

    /** Harm prevented: the factors Porelo hands on stop the installed adapter, or pass unread. */
    @Test
    void theExecutableTakesTheLimitsLineAndRefusesABadOne() throws Exception {
        Path installed = executable();

        Process good =
                new ProcessBuilder(installed.toString(), "--limits", "services=2.5", "describe")
                        .redirectErrorStream(true)
                        .start();
        Process bad =
                new ProcessBuilder(installed.toString(), "--limits", "services=0", "describe")
                        .redirectErrorStream(true)
                        .start();

        assertThat(good.waitFor(30, TimeUnit.SECONDS)).as("ends").isTrue();
        assertThat(good.exitValue()).as("a good line, then the mode").isZero();
        assertThat(bad.waitFor(30, TimeUnit.SECONDS)).as("ends").isTrue();
        assertThat(bad.exitValue()).as("refused before anything runs").isEqualTo(64);
        assertThat(new String(bad.getInputStream().readAllBytes(), StandardCharsets.UTF_8))
                .as("says which option is wrong")
                .contains("--limits:");
    }

    /** Harm prevented: the settings a task needs never arrive from the installed adapter. */
    @Test
    void theExecutableWritesTheSettingsAsTheCodeDoes() throws IOException {
        List<Repository> asked = List.of(new Repository("npm", "http://127.0.0.1:9421/npm/"));

        try (InstalledEcosystem adapter = new InstalledEcosystem(executable(), root)) {
            List<File> files = adapter.configure(asked);

            assertThat(files).as("the same file").isEqualTo(new NpmEcosystem().configure(asked));
        }
    }

    /** Harm prevented: a real fault of the installed adapter is lost among lines without one. */
    @Test
    void theExecutableWritesNoErrorOutputWhenNothingIsWrong() throws IOException {
        QuietDetect.writesNoErrorOutput(executable(), root);
    }

    /** Harm prevented: the installed adapter is ended before its last spans went out. */
    @Test
    void theExecutablesCallsArePartOfTheCallersTrace() throws IOException {
        TracedResolve.isPartOfTheCallersTrace(executable(), root, checkout());
    }

    /**
     * Harm prevented: the installed adapter passes the person's proxy by, or loses the project's
     * tools when it cannot reach a vendor.
     */
    @Test
    void theExecutableResolvesThroughTheProxyItIsGiven() throws Exception {
        Fixture f = checkout();
        Path installed = executable();
        Detection detected = new NpmEcosystem().detect(f.checkout, f.home);

        // A proxy that writes down what it is asked, then hangs up.
        try (ServerSocket proxy = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> asked =
                    CompletableFuture.supplyAsync(
                            () -> {
                                // Closed after it: the next requests are refused at once.
                                try (proxy;
                                        Socket one = proxy.accept()) {
                                    return new BufferedReader(
                                                    new InputStreamReader(
                                                            one.getInputStream(),
                                                            StandardCharsets.US_ASCII))
                                            .readLine();
                                } catch (IOException e) {
                                    return "no request: " + e;
                                }
                            });
            try (InstalledEcosystem adapter =
                    InstalledEcosystem.forResolve(
                            installed,
                            root,
                            Map.of("HTTPS_PROXY", "http://127.0.0.1:" + proxy.getLocalPort()))) {
                Resolution resolved =
                        adapter.resolve(f.checkout, f.home, detected.findings(), detected.tools());
                List<Finding> answered = resolved.findings();

                assertThat(asked.get(10, TimeUnit.SECONDS))
                        .as("the first vendor, asked through the proxy")
                        .startsWith("CONNECT nodejs.org:443 ");
                assertThat(answered)
                        .as("the view proposed, as it was found")
                        .containsAll(
                                detected.findings().stream()
                                        .filter(x -> x.part() == Finding.Part.VIEW)
                                        .toList())
                        .anyMatch(x -> x.part() == Finding.Part.VIEW);
                assertThat(answered)
                        .as("the Node is unknown, saying the vendor did not answer")
                        .filteredOn(x -> x.key().equals("node.version"))
                        .singleElement()
                        .satisfies(
                                x ->
                                        assertThat(x.note())
                                                .as("what was asked, and why it is not there")
                                                .contains("nodejs.org did not answer"));
                assertThat(resolved.tools())
                        .as("each tool looked up, with what is asked of it")
                        .noneMatch(x -> x.failure().equals(Tools.NOT_LOOKED_UP))
                        .anySatisfy(x -> assertThat(x.failure()).contains("did not answer"))
                        .extracting(Tool::key, Tool::asks)
                        .containsExactlyElementsOf(
                                detected.tools().stream()
                                        .map(x -> tuple(x.key(), x.asks()))
                                        .toList());
                assertThat(answered)
                        .as("nothing fetched")
                        .noneMatch(x -> x.key().startsWith("run."));
            }
        }
    }

    /** Harm prevented: the TOML reader works on the JVM and fails in the installed adapter. */
    @Test
    void theExecutableReadsAMiseToml() throws IOException {
        Fixture f =
                new Fixture(root)
                        .write("package.json", "{}")
                        .write("mise.toml", "[tools]\nnode = \"26.15.1\"\n");

        try (InstalledEcosystem adapter = new InstalledEcosystem(executable(), root)) {
            assertThat(adapter.detect(f.checkout, f.home).findings())
                    .as("the Node it names")
                    .filteredOn(one -> one.key().equals(NodeNeed.KEY))
                    .singleElement()
                    .satisfies(one -> assertThat(one.value()).isEqualTo("26.15.1"))
                    .satisfies(one -> assertThat(one.file()).isEqualTo("mise.toml"));

            f.write("mise.toml", "[tools\n");
            assertThat(adapter.detect(f.checkout, f.home))
                    .as("a broken one, as on the JVM")
                    .isEqualTo(new NpmEcosystem().detect(f.checkout, f.home));
        }
    }
}
