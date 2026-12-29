package org.fuin.porelo.ecosystem.gradle;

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
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.InstalledEcosystem;
import org.fuin.porelo.ecosystem.api.Repository;
import org.fuin.porelo.ecosystem.api.Resolution;
import org.fuin.porelo.ecosystem.api.Tool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs only with the executable built: what a JVM finds by itself, an image must be told of. */
class NativeExecutableIT {
    @TempDir Path root;

    // As the package installs it, in an adapter directory named for it: Porelo refuses one whose
    // directory names anything else.
    private Path executable() throws IOException {
        Path dir = Files.createDirectories(root.resolve("adapters").resolve(GradleEcosystem.NAME));
        return Files.copy(
                Path.of(System.getProperty("test.native.executable")), dir.resolve("adapter"));
    }

    private Fixture checkout() throws IOException {
        return new Fixture(root)
                .wrapper("9.5.1")
                .own(".gradle/gradle.properties", "corpPassword=invented-s3cr3t\n")
                // The catalog's parser is generated code, which an image could lack a part of.
                .write("gradle/libs.versions.toml", "[versions]\njava = \"21\"\n")
                .write("src/main/java/A.java", "import javax.swing.*;\nclass A extends JFrame {}")
                .write(
                        "build.gradle",
                        """
                        apply plugin: 'application'
                        java { toolchain { languageVersion = JavaLanguageVersion.of(libs.versions.java.get()) } }
                        repositories {
                            maven { url 'https://corp.example/m2'; credentials { password corpPassword } }
                            maven { url made() }
                        }
                        """);
    }

    /** Harm prevented: the adapter works in the tests and fails where it is installed. */
    @Test
    void theExecutableAnswersOverItsSocketAsTheCodeDoes() throws IOException {
        Fixture f = checkout();

        try (InstalledEcosystem adapter = new InstalledEcosystem(executable(), root)) {
            Detection answered = adapter.detect(f.checkout, f.home);

            assertThat(adapter.ecosystem()).as("what it is installed under").isEqualTo("gradle");
            assertThat(answered)
                    .as("the same answer as on the JVM")
                    .isEqualTo(new GradleEcosystem().detect(f.checkout, f.home));
            assertThat(answered.unplaced()).as("and what it places nowhere").isNotEmpty();
            assertThat(answered.findings())
                    .as("through the catalog")
                    .anyMatch(x -> x.key().equals("gradle.java.version") && x.value().equals("21"));
            assertThat(answered.toString()).doesNotContain("invented-s3cr3t");
        }
    }

    /** Harm prevented: a broken catalog ends the installed adapter, whose stack is another. */
    @Test
    void theExecutableAnswersACatalogNestedWithoutEnd() throws IOException {
        Fixture f = checkout().write("gradle/libs.versions.toml", "a = " + "[".repeat(500_000));

        try (InstalledEcosystem adapter = new InstalledEcosystem(executable(), root)) {
            assertThat(adapter.detect(f.checkout, f.home).unplaced())
                    .anyMatch(u -> u.file().equals("gradle/libs.versions.toml"));
        }
    }

    /** Harm prevented: the installed adapter is refused by Porelo, or never asked to resolve. */
    @Test
    void theExecutableDescribesTheBuildToolServiceItServes() throws Exception {
        Process described =
                new ProcessBuilder(executable().toString(), "--limits", "services=2.5", "describe")
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start();

        String said =
                new String(described.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                        .strip();

        assertThat(described.waitFor(30, TimeUnit.SECONDS)).as("ends").isTrue();
        assertThat(described.exitValue()).as("describe succeeds").isZero();
        assertThat(said)
                .as("the describe Porelo reads")
                .isEqualTo(
                        "{\"adapter\":\"gradle\",\"services\":[{\"name\":\"build-tool\","
                                + "\"contract\":\"Ecosystem\",\"version\":\"7.0\","
                                + "\"functions\":[\"detect\",\"configure\",\"resolve\"],"
                                + "\"credentialKinds\":[\"basic\",\"header\"]}]}");
    }

    /** Harm prevented: the init script a task needs is not in the installed adapter. */
    @Test
    void theExecutableWritesTheInitScriptAsTheCodeDoes() throws IOException {
        List<Repository> asked =
                List.of(new Repository("gradle-corp-0123abcd", "http://127.0.0.1:9420/corp/"));

        try (InstalledEcosystem adapter = new InstalledEcosystem(executable(), root)) {
            assertThat(adapter.configure(asked))
                    .as("the same file")
                    .isNotEmpty()
                    .isEqualTo(new GradleEcosystem().configure(asked));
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

    /** Harm prevented: the installed adapter passes the person's proxy by. */
    @Test
    void theExecutableResolvesThroughTheProxyItIsGiven() throws Exception {
        Fixture f = checkout();
        Detection detected = f.detect();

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
                            executable(),
                            root,
                            Map.of("HTTPS_PROXY", "http://127.0.0.1:" + proxy.getLocalPort()))) {
                Resolution resolved =
                        adapter.resolve(f.checkout, f.home, detected.findings(), detected.tools());
                List<Finding> answered = resolved.findings();

                assertThat(asked.get(10, TimeUnit.SECONDS))
                        .as("a vendor, asked through the proxy")
                        .matches("CONNECT (services\\.gradle\\.org|api\\.adoptium\\.net):443 .*");
                assertThat(resolved.tools())
                        .as("each tool, whose package or wrapper brings what is asked")
                        .allSatisfy(x -> assertThat(x.failure()).isEmpty())
                        .extracting(Tool::key, Tool::asks)
                        .containsExactlyElementsOf(
                                detected.tools().stream()
                                        .map(x -> tuple(x.key(), x.asks()))
                                        .toList());
                assertThat(answered)
                        .as("the view proposed, as it was found")
                        .containsAll(
                                detected.findings().stream()
                                        .filter(x -> x.part() == Finding.Part.VIEW)
                                        .toList())
                        .anyMatch(x -> x.part() == Finding.Part.VIEW);
                assertThat(answered)
                        .as("nothing fetched, and the JDK's package stays")
                        .noneMatch(x -> x.key().startsWith("run."))
                        .anyMatch(x -> x.key().equals("package.openjdk-21-jdk-headless"));
            }
        }
    }
}
