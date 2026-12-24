package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.properties;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Harm prevented: a slow start is searched for in the adapter while a vendor was slow. */
@Timeout(60)
class TheCallersTraceTest {
    @TempDir Path root;

    @Test
    void aResolveAndItsRequestsArriveThoughTheAdapterIsEndedRightAfter() throws IOException {
        Fixture f = new Fixture(root);
        f.pom("pom.xml", project("child", properties("maven.compiler.release", "25")));

        TracedResolve.isPartOfTheCallersTrace(launcher(root), root, f);
    }

    @Test
    void theAdapterSaysThePackagesVersion() {
        assertThat(MavenEcosystem.version()).as("filled in by the build").matches("\\d+\\.\\d+.*");
    }

    // The adapter's main as a process of its own, as the executable is, on the JVM of the test.
    static Path launcher(Path root) throws IOException {
        Path dir = Files.createDirectories(root.resolve("adapters").resolve(MavenEcosystem.NAME));
        Path arguments =
                Files.writeString(
                        root.resolve("java.args"),
                        "-cp \""
                                + System.getProperty("java.class.path")
                                + "\"\n"
                                + MavenEcosystem.class.getName()
                                + "\n");
        Path script =
                Files.writeString(
                        dir.resolve("adapter"),
                        "#!/bin/sh\nexec '"
                                + Path.of(System.getProperty("java.home"), "bin", "java")
                                + "' '@"
                                + arguments
                                + "' \"$@\"\n");
        return Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
    }
}
