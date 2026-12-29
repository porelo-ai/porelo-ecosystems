package org.fuin.porelo.ecosystem.flutter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Tools;
import org.fuin.porelo.ecosystem.shared.Unplaced;
import org.fuin.porelo.ecosystem.shared.YamlText;
import org.jspecify.annotations.Nullable;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;

/** The one SDK a checkout's packages need: Flutter, which holds a Dart SDK, or Dart alone. */
final class SdkNeeds {
    /** The key of the Flutter SDK's version. */
    static final String FLUTTER = "flutter.version";

    /** The key of the Dart SDK's version. */
    static final String DART = "dart.version";

    private final FilePlaces places;
    private final SdkAsk dart = new SdkAsk(DART);
    private final SdkAsk flutter = new SdkAsk(FLUTTER);
    private @Nullable Place dependsOnFlutter;

    SdkNeeds(FilePlaces places) {
        this.places = places;
    }

    void read(Packages.Member member) {
        Node environment = YamlText.get(member.content(), "environment");
        SdkRange ofDart =
                range(YamlText.get(environment, "sdk"))
                        .map(SdkRange::asDart3ReadsIt)
                        .orElse(SdkRange.ANY);
        for (Map.Entry<ScalarNode, Node> one : YamlText.entries(environment).entrySet()) {
            Place at = places.of(member.pubspec(), YamlText.line(one.getKey()));
            Optional<SdkRange> range = range(one.getValue());
            switch (one.getKey().getValue()) {
                case "sdk" -> add(dart, range.map(read -> ofDart), at, one.getValue());
                case "flutter" ->
                        add(
                                flutter,
                                range.map(read -> read.asPubReadsFlutter(ofDart)),
                                at,
                                one.getValue());
                default -> {
                    // Another SDK's constraint says nothing of these two.
                }
            }
        }
        for (Packages.Dependency one : member.dependencies()) {
            if (dependsOnFlutter == null
                    && "flutter".equals(YamlText.scalar(YamlText.get(one.source(), "sdk")))) {
                dependsOnFlutter = places.of(one.file(), YamlText.line(one.name()));
            }
        }
    }

    private static Optional<SdkRange> range(@Nullable Node constraint) {
        return Optional.ofNullable(YamlText.scalar(constraint)).flatMap(SdkRange::parse);
    }

    private static void add(SdkAsk ask, Optional<SdkRange> range, Place at, Node constraint) {
        String written = Objects.requireNonNullElse(YamlText.scalar(constraint), "");
        range.ifPresentOrElse(
                read -> ask.add(read, at, written), () -> ask.addWithoutVersion(at, written));
    }

    /** The lines that name no version though they should, where other lines answer. */
    List<Unplaced> leftOut() {
        return Stream.concat(dart.leftOut().stream(), flutter.leftOut().stream()).toList();
    }

    boolean needsFlutter() {
        return dependsOnFlutter != null || !flutter.isEmpty();
    }

    /** The versions asked, read once after every package. */
    List<Finding> findings() {
        SdkPins pins = new SdkPins(places);
        List<Finding> findings = new ArrayList<>();
        if (needsFlutter()) {
            pins.addFlutter(flutter);
            findings.add(
                    asked(
                            flutter,
                            "what every file that names a version of Flutter allows",
                            "a package depends on Flutter and no file names its version",
                            dependsOnFlutter));
        } else {
            pins.addDart(dart);
        }
        findings.add(
                asked(
                        dart,
                        "what every package allows of Dart",
                        "no file names a version of Dart",
                        null));
        return findings;
    }

    /**
     * The SDK as a tool, and beside Flutter the Dart its archive holds.
     *
     * @param findings what {@link #findings} answered
     */
    List<Tool> tools(List<Finding> findings) {
        // One that is unknown leaves nothing to choose by, for the other either.
        String failure =
                findings.stream()
                        .filter(Finding::unknown)
                        .map(one -> one.file() + ":" + one.line() + ": " + one.note())
                        .reduce(Tools::both)
                        .orElse(Tools.NOT_LOOKED_UP);
        Tool ofDart = Tools.tool("dart", "Dart", "", failure, dart.asks(), List.of());
        return needsFlutter()
                ? List.of(
                        Tools.tool("flutter", "Flutter", "", failure, flutter.asks(), List.of()),
                        ofDart)
                : List.of(ofDart);
    }

    private static Finding asked(
            SdkAsk ask, String note, String noteOfNone, @Nullable Place placeOfNone) {
        if (!ask.isEmpty()) {
            return ask.finding(note);
        }
        ask.add(
                SdkRange.ANY,
                placeOfNone == null ? new Place("", 0, Origin.MACHINE) : placeOfNone,
                "");
        return ask.finding(noteOfNone);
    }
}
