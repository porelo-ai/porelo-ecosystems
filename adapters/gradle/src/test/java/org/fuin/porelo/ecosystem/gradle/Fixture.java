package org.fuin.porelo.ecosystem.gradle;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;

/** A checkout and a home, written as the real files would be. */
final class Fixture {
    final Path checkout;
    final Path home;

    Fixture(Path root) throws IOException {
        checkout = Files.createDirectories(root.resolve("checkout"));
        home = Files.createDirectories(root.resolve("home"));
    }

    /** Writes a file of the checkout. */
    Fixture write(String file, String text) throws IOException {
        return write(checkout.resolve(file), text);
    }

    /** Writes a file of the person's. */
    Fixture own(String file, String text) throws IOException {
        return write(home.resolve(file), text);
    }

    /** A wrapper that brings a version from Gradle's own server. */
    Fixture wrapper(String version) throws IOException {
        return write("gradlew", "")
                .write("gradle/wrapper/gradle-wrapper.jar", "")
                .write(
                        Wrapper.FILE,
                        "distributionBase=GRADLE_USER_HOME\ndistributionUrl=https\\://services.gradle.org/distributions/gradle-"
                                + version
                                + "-bin.zip\n");
    }

    Detection detect() {
        return new GradleEcosystem().detect(checkout, home);
    }

    /** The one finding of a key. */
    Finding only(String key) {
        List<Finding> found =
                detect().findings().stream().filter(f -> f.key().equals(key)).toList();
        if (found.size() != 1) {
            throw new AssertionError(key + " was found " + found.size() + " times in " + detect());
        }
        return found.get(0);
    }

    /** The values of every key that starts so. */
    List<String> values(String prefix) {
        return values(detect().findings(), prefix);
    }

    static List<String> values(List<Finding> findings, String prefix) {
        return findings.stream()
                .filter(f -> f.key().startsWith(prefix))
                .map(Finding::value)
                .toList();
    }

    private Fixture write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
        return this;
    }
}
