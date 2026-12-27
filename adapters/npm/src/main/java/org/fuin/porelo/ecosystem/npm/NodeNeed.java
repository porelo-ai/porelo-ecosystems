package org.fuin.porelo.ecosystem.npm;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.JsonNode;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Workflows;

/**
 * Which Node a checkout asks for, as written; {@code Resolve} makes it exact. A file that pins it
 * for a developer comes first, then what the project's own workflows run, then the range it
 * supports.
 */
final class NodeNeed {
    static final String KEY = "node.version";

    /** Asked for nothing: the newest line with long-term support. */
    static final String NEWEST_LTS = "lts/*";

    private static final Pattern ALIAS =
            Pattern.compile("lts/(\\*|[a-z]+)|node|stable|latest|current");
    private static final Pattern IN_WORKFLOW =
            Pattern.compile("v?\\d{1,6}(\\.(\\d{1,6}|x|X|\\*)){0,2}");

    private NodeNeed() {}

    static Finding of(Checkout checkout) {
        for (String name : List.of(".nvmrc", ".node-version")) {
            Optional<Finding> pinned = firstLine(checkout, name);
            if (pinned.isPresent()) {
                return pinned.get();
            }
        }
        Optional<Finding> mise = MisePin.of(checkout);
        if (mise.isPresent()) {
            return mise.get();
        }
        JsonNode manifest = checkout.manifest();
        return written(checkout, manifest.at("volta", "node"), "volta.node")
                .or(() -> written(checkout, runtime(manifest), "devEngines.runtime"))
                .or(() -> tested(checkout))
                .or(
                        () ->
                                written(
                                        checkout,
                                        manifest.at("engines", "node"),
                                        "the range engines.node supports"))
                .orElseGet(
                        () ->
                                Answers.tool(
                                        KEY,
                                        NEWEST_LTS,
                                        new Place("", 0, Origin.MACHINE),
                                        "the checkout names no Node, so the newest line with"
                                                + " long-term support is taken"));
    }

    private static Optional<JsonNode> runtime(JsonNode manifest) {
        return ManagerNeed.oneOrMore(manifest.at("devEngines", "runtime"))
                .filter(one -> one.at("name").flatMap(JsonNode::text).orElse("").equals("node"))
                .findFirst()
                .flatMap(one -> one.at("version"));
    }

    private static Optional<Finding> written(
            Checkout checkout, Optional<JsonNode> version, String note) {
        return version.flatMap(
                node ->
                        node.text()
                                .filter(text -> !text.isBlank())
                                .map(text -> asked(text, checkout.inManifest(node), note)));
    }

    // Each the supported range takes, as one choice: the newest may have no release yet.
    private static Optional<Finding> tested(Checkout checkout) {
        String engines =
                checkout.manifest().at("engines", "node").flatMap(JsonNode::text).orElse("");
        Map<Long, Workflows.Input> newestFirst = new TreeMap<>(Comparator.reverseOrder());
        Workflows.inputs(checkout.root(), "actions/setup-node", "node-version").stream()
                .filter(input -> IN_WORKFLOW.matcher(input.value()).matches())
                .filter(input -> supports(engines, input.value()))
                .forEach(
                        input ->
                                newestFirst.putIfAbsent(
                                        VersionRange.number(newestOf(input.value())), input));
        return newestFirst.values().stream()
                .findFirst()
                .map(
                        newest ->
                                asked(
                                        newestFirst.values().stream()
                                                .map(Workflows.Input::value)
                                                .collect(Collectors.joining(" || ")),
                                        newest.place(),
                                        newestFirst.size() == 1
                                                ? "the newest Node its workflows run"
                                                : "the versions its workflows run, of which the"
                                                        + " newest released one is taken, one with"
                                                        + " long-term support first"));
    }

    private static boolean supports(String engines, String version) {
        try {
            return VersionRange.of(engines).takes(newestOf(version));
        } catch (IllegalArgumentException e) {
            // A range nobody can read excludes nothing.
            return true;
        }
    }

    // The end of what is written: 22 is asked as its newest release, not as 22.0.0.
    private static String newestOf(String version) {
        String[] parts = version.replaceFirst("^v", "").split("\\.");
        String minor = parts.length > 1 && parts[1].matches("\\d+") ? parts[1] : "999999";
        String patch = parts.length > 2 && parts[2].matches("\\d+") ? parts[2] : "999999";
        return parts[0] + "." + minor + "." + patch;
    }

    private static Optional<Finding> firstLine(Checkout checkout, String name) {
        Path file = checkout.file(name);
        List<String> lines =
                BoundedFile.text(file, BoundedFile.BY_HAND)
                        .map(text -> text.lines().toList())
                        .orElse(List.of());
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).replaceFirst("#.*", "").strip();
            if (!line.isEmpty()) {
                return Optional.of(asked(line, checkout.at(file, i + 1), name));
            }
        }
        return Optional.empty();
    }

    /** What a place asks for, or that it is unknown when that is no version, range or name. */
    static Finding asked(String version, Place place, String note) {
        String plain = version.strip().toLowerCase(Locale.ROOT);
        if (!ALIAS.matcher(plain).matches()) {
            try {
                VersionRange.of(plain);
            } catch (IllegalArgumentException e) {
                return Answers.unknown(
                        Finding.Part.TOOLS, KEY, place, note + " names no version or range");
            }
        }
        return Answers.tool(KEY, plain, place, note);
    }
}
