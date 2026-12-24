package org.fuin.porelo.ecosystem.flutter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;

/** A checkout and a home, written as the real files would be. */
final class Fixture {
    /** What a package that builds on Flutter depends on; the last line of what precedes ends. */
    static final String USES_FLUTTER = "dependencies:\n  flutter:\n    sdk: flutter\n";

    final Path checkout;
    final Path home;

    Fixture(Path root) throws IOException {
        checkout = Files.createDirectories(root.resolve("checkout"));
        home = Files.createDirectories(root.resolve("home"));
    }

    /** A pubspec's head; its constraint on Dart stands on line 3. */
    static String pubspec(String dart) {
        return "name: some\nenvironment:\n  sdk: '" + dart + "'\n";
    }

    Fixture file(String relative, String content) throws IOException {
        return write(checkout.resolve(relative), content);
    }

    Fixture tokens(String json) throws IOException {
        return write(home.resolve(".config/dart/pub-tokens.json"), json);
    }

    Detection detect() {
        return new FlutterEcosystem().detect(checkout, home);
    }

    List<String> keys() {
        return detect().findings().stream().map(Finding::key).toList();
    }

    Finding find(String key) {
        Detection detection = detect();
        return detection.findings().stream()
                .filter(one -> one.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new AssertionError(key + " is not among " + detection));
    }

    private Fixture write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        return this;
    }
}
