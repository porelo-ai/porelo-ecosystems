package org.fuin.porelo.ecosystem.npm;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;

/** A checkout and a home, as a person has them. */
final class Fixture {
    static final String WORKFLOW =
            """
            jobs:
              test:
                strategy:
                  matrix:
                    node: [16, 22.x, 20]
                steps:
                  - uses: actions/setup-node@v4
                    with:
                      node-version: ${{ matrix.node }}
            """;

    static final String LOCK =
            """
            {"lockfileVersion": 3, "packages": {
                "": {"name": "app"},
                "node_modules/nan": {
                  "resolved": "https://registry.npmjs.org/nan/-/nan-2.0.0.tgz"
                },
                "node_modules/a/node_modules/@s/x": {
                  "resolved": "git+ssh://git@github.com/s/x.git#abc",
                  "hasInstallScript": true
                }}}
            """;

    final Path checkout;
    final Path home;

    Fixture(Path root) throws IOException {
        checkout = Files.createDirectories(root.resolve("checkout"));
        home = Files.createDirectories(root.resolve("home"));
    }

    Fixture write(String name, String text) throws IOException {
        return write(checkout, name, text);
    }

    Fixture home(String name, String text) throws IOException {
        return write(home, name, text);
    }

    private Fixture write(Path folder, String name, String text) throws IOException {
        Path file = folder.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
        return this;
    }

    Detection detect() {
        return new NpmEcosystem().detect(checkout, home);
    }

    Finding found(String key) {
        return detect().findings().stream()
                .filter(f -> f.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no finding " + key));
    }

    static Finding finding(String key, String value) {
        return new Finding(
                Finding.Part.TOOLS,
                key,
                value,
                "package.json",
                3,
                Finding.Origin.CHECKOUT,
                false,
                "as read");
    }
}
