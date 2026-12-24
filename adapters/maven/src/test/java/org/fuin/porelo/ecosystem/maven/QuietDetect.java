package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.properties;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.fuin.porelo.ecosystem.api.InstalledEcosystem;

/** A detect of an adapter's process with nothing wrong in it, and what its error output held. */
final class QuietDetect {
    private QuietDetect() {}

    static void writesNoErrorOutput(Path executable, Path root) throws IOException {
        Fixture f = new Fixture(root);
        f.pom("pom.xml", project("child", properties("maven.compiler.release", "25")));
        Path errors = root.resolve("errors.txt");
        Path dir = Files.createDirectories(root.resolve("quiet").resolve(MavenEcosystem.NAME));
        Path script =
                Files.writeString(
                        dir.resolve("adapter"),
                        // A collector this machine names may be out of reach, which is a fault.
                        "#!/bin/sh\nOTEL_SDK_DISABLED=true exec '"
                                + executable
                                + "' \"$@\" 2>> '"
                                + errors
                                + "'\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));

        try (InstalledEcosystem adapter = new InstalledEcosystem(script, root)) {
            assertThat(adapter.detect(f.checkout, f.home).findings())
                    .as("the checkout was read")
                    .isNotEmpty();
        }

        assertThat(errors).as("the error output of a run with nothing wrong").isEmptyFile();
    }
}
