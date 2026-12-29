package org.fuin.porelo.ecosystem.pip;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Unplaced;

/** A checkout and a home a test fills, and what the adapter answers for them. */
final class Checkout {
    /** Asks for a Python and uv that Resolve looks up. */
    static final String UV_PROJECT =
            """
            [project]
            requires-python = ">=3.14"
            [tool.uv]
            """;

    final Path checkout;
    final Path home;
    final Path machine;

    Checkout(Path root) throws IOException {
        checkout = Files.createDirectories(root.resolve("checkout"));
        home = Files.createDirectories(root.resolve("home"));
        machine = Files.createDirectories(root.resolve("etc")).resolve("pip.conf");
    }

    Checkout write(String name, String text) throws IOException {
        return write(checkout.resolve(name), text);
    }

    Checkout pipConf(String text) throws IOException {
        return write(home.resolve(".config/pip/pip.conf"), text);
    }

    Checkout write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
        return this;
    }

    Detection detect() {
        return PipEcosystem.detect(checkout, home, List.of(machine));
    }

    List<String> keys() {
        return detect().findings().stream().map(Finding::key).toList();
    }

    /** The one finding of a key. */
    Finding one(String key) {
        return one(detect().findings(), key);
    }

    static Finding one(List<Finding> findings, String key) {
        List<Finding> found = findings.stream().filter(f -> f.key().equals(key)).toList();
        if (found.size() != 1) {
            throw new AssertionError(found.size() + " findings of " + key + " in " + findings);
        }
        return found.getFirst();
    }

    /** What the answer names at a file and cannot take into account. */
    List<Unplaced> leftOutAt(String file) {
        return detect().unplaced().stream().filter(one -> one.file().equals(file)).toList();
    }

    // Each reader once: TOML, YAML, JSON, INI and the lines of a requirements file.
    static Checkout forEachReader(Path root) throws IOException {
        return new Checkout(root)
                .write(
                        "pyproject.toml",
                        """
                        [project]
                        requires-python = ">=3.14"
                        classifiers = ["Programming Language :: Python :: 3.15"]
                        dependencies = ["ä @ https://direct.example.org/a.whl"]
                        [tool.uv]
                        required-version = ">=0.5"
                        [[tool.uv.index]]
                        url = "https://builder:invented@index.example.org/simple"
                        [tool.other]
                        numbers = [1, 2.5, 0x1F, true]
                        moment = 2026-01-01T00:00:00Z
                        nested = { text = """
                                + "\"\"\"a\nb\"\"\" }\n")
                .write("setup.cfg", "[options]\npython_requires = >=3.9\n")
                .write("setup.py", "setup(entry_points={'gui_scripts': ['a = a:b']})")
                .write("Pipfile.lock", "{\"_meta\": {\"sources\": []}}")
                .write(
                        ".github/workflows/ci.yml",
                        "jobs: {a: {steps: [{uses: actions/setup-python@v6, with: {python-version: '3.14'}}]}}")
                .pipConf("[global]\nindex-url = https://me:invented@mine.example.org/simple\n");
    }

    /**
     * Two empty readings are the same too, so comparing them does not show that a file was read.
     */
    static void assertEachReaderRead(Detection answered) {
        assertThat(answered.findings())
                .as("what TOML and pip's settings name")
                .extracting(Finding::key)
                .contains(
                        "python.version",
                        "uv.version",
                        "browser",
                        "host.direct.example.org",
                        "host.index.example.org",
                        "repository.index-simple");
        assertThat(answered.unplaced())
                .as("a login at its line, and no file it could not read")
                .isNotEmpty()
                .noneMatch(one -> one.note().contains("no valid TOML"));
    }
}
