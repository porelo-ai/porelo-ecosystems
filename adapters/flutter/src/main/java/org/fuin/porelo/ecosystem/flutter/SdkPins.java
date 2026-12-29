package org.fuin.porelo.ecosystem.flutter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.JsonNode;
import org.fuin.porelo.ecosystem.shared.Place;

/** The version a version manager's file at the root names: fvm's, and asdf's or mise's. */
final class SdkPins {
    private static final Pattern TOOL = Pattern.compile("\\s*(flutter|dart)\\s+([^\\s#]+).*");
    private static final Pattern STABLE =
            Pattern.compile("(\\d{1,6}\\.\\d{1,6}\\.\\d{1,6})(?:-stable)?");
    // A manager's words for the newest stable release.
    private static final List<String> NEWEST = List.of("stable", "latest");

    private final FilePlaces places;

    SdkPins(FilePlaces places) {
        this.places = places;
    }

    void addFlutter(SdkAsk ask) {
        fvm(ask);
        toolVersions("flutter", ask);
    }

    void addDart(SdkAsk ask) {
        toolVersions("dart", ask);
    }

    private void fvm(SdkAsk ask) {
        Path file = places.checkout().resolve(".fvmrc");
        if (!Files.exists(file)) {
            // Its name before, which fvm still reads.
            file = places.checkout().resolve(".fvm/fvm_config.json");
        }
        Path read = file;
        Optional<String> text = read(file, ask);
        if (text.isEmpty()) {
            return;
        }
        try {
            JsonNode pins = JsonNode.parse(text.get());
            pins.at("flutterSdkVersion")
                    .or(() -> pins.at("flutter"))
                    .ifPresent(pin -> add(pin.text().orElse(""), places.of(read, pin.line()), ask));
        } catch (IOException e) {
            ask.unreadable(places.of(file, 1), "fvm's file is not read: " + e.getMessage(), "");
        }
    }

    private void toolVersions(String tool, SdkAsk ask) {
        Path file = places.checkout().resolve(".tool-versions");
        List<String> lines = read(file, ask).map(text -> text.lines().toList()).orElse(List.of());
        for (int i = 0; i < lines.size(); i++) {
            Matcher line = TOOL.matcher(lines.get(i));
            if (line.matches() && line.group(1).equals(tool)) {
                add(line.group(2), places.of(file, i + 1), ask);
                return;
            }
        }
    }

    private Optional<String> read(Path file, SdkAsk ask) {
        if (BoundedFile.unreadable(file, BoundedFile.BY_HAND)) {
            ask.unreadable(places.of(file, 1), "the file is too large or cannot be read", "");
        }
        return BoundedFile.text(file, BoundedFile.BY_HAND);
    }

    private static void add(String version, Place at, SdkAsk ask) {
        Matcher stable = STABLE.matcher(version);
        if (NEWEST.contains(version)) {
            ask.add(SdkRange.ANY, at, version);
        } else if (stable.matches()) {
            SdkRange.parse(stable.group(1)).ifPresent(exact -> ask.add(exact, at, version));
        } else {
            ask.unreadable(at, "the version pinned here is no stable release", version);
        }
    }
}
