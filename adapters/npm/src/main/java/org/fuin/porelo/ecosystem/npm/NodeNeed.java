package org.fuin.porelo.ecosystem.npm;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.ToolAsk;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Asked;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.JsonNode;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Tools;
import org.fuin.porelo.ecosystem.shared.Unplaced;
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

    /**
     * What the checkout asks. The first place decides, and every other that names a version is kept
     * beside it; the workflows' only where they decide, as one that tests several asks for none.
     *
     * @param unread takes each workflow that had to be read and was not
     */
    static Asked of(Checkout checkout, Consumer<Unplaced> unread) {
        JsonNode manifest = checkout.manifest();
        List<Asked> pins =
                Stream.of(
                                firstLine(checkout, ".nvmrc"),
                                firstLine(checkout, ".node-version"),
                                MisePin.of(checkout),
                                written(checkout, manifest.at("volta", "node"), "volta.node"),
                                written(checkout, runtime(manifest), "devEngines.runtime"))
                        .flatMap(Optional::stream)
                        .toList();
        Optional<Asked> engines =
                written(
                        checkout,
                        manifest.at("engines", "node"),
                        "the range engines.node supports");
        Optional<Asked> tested = Optional.empty();
        if (pins.isEmpty()) {
            Workflows.unread(checkout.root()).forEach(unread);
            tested = tested(checkout);
        }
        List<Asked> all =
                Stream.concat(pins.stream(), Stream.concat(tested.stream(), engines.stream()))
                        .toList();
        if (all.isEmpty()) {
            return Asked.byNobody(
                    Answers.tool(
                            KEY,
                            NEWEST_LTS,
                            new Place("", 0, Origin.MACHINE),
                            "the checkout names no Node, so the newest line with long-term support"
                                    + " is taken"));
        }
        return new Asked(
                all.getFirst().finding(),
                all.stream().flatMap(one -> one.asks().stream()).toList());
    }

    /** Whether a version meets what a place asks; one that cannot be compared is met. */
    static boolean meets(ToolAsk ask, String version) {
        // A workflow's versions are a choice, of which one is taken.
        return ask.file().startsWith(Workflows.FOLDER) || VersionRange.meets(ask.value(), version);
    }

    private static Optional<JsonNode> runtime(JsonNode manifest) {
        return ManagerNeed.oneOrMore(manifest.at("devEngines", "runtime"))
                .filter(one -> one.at("name").flatMap(JsonNode::text).orElse("").equals("node"))
                .findFirst()
                .flatMap(one -> one.at("version"));
    }

    private static Optional<Asked> written(
            Checkout checkout, Optional<JsonNode> version, String note) {
        return version.flatMap(
                node ->
                        node.text()
                                .filter(text -> !text.isBlank())
                                .map(text -> asked(text, text, checkout.inManifest(node), note)));
    }

    // Each the supported range takes, as one choice: the newest may have no release yet.
    private static Optional<Asked> tested(Checkout checkout) {
        String engines =
                checkout.manifest().at("engines", "node").flatMap(JsonNode::text).orElse("");
        List<Workflows.Input> newestFirst =
                Workflows.inputs(checkout.root(), "actions/setup-node", "node-version").stream()
                        .filter(input -> IN_WORKFLOW.matcher(input.value()).matches())
                        .filter(input -> supports(engines, input.value()))
                        .sorted(
                                Comparator.comparingLong(
                                                (Workflows.Input input) ->
                                                        VersionRange.number(
                                                                newestOf(input.value())))
                                        .reversed())
                        .toList();
        if (newestFirst.isEmpty()) {
            return Optional.empty();
        }
        Map<Long, String> each = new LinkedHashMap<>();
        newestFirst.forEach(
                input ->
                        each.putIfAbsent(
                                VersionRange.number(newestOf(input.value())), input.value()));
        return Optional.of(
                new Asked(
                        finding(
                                String.join(" || ", each.values()),
                                newestFirst.getFirst().place(),
                                each.size() == 1
                                        ? "the newest Node its workflows run"
                                        : "the versions its workflows run, of which the newest"
                                                + " released one is taken, one with long-term"
                                                + " support first"),
                        newestFirst.stream()
                                .flatMap(one -> Tools.ask(one.value(), one.place()).stream())
                                .toList()));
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

    private static Optional<Asked> firstLine(Checkout checkout, String name) {
        Path file = checkout.file(name);
        if (BoundedFile.unreadable(file, BoundedFile.BY_HAND)) {
            return Optional.of(
                    Asked.byNobody(
                            Answers.unknown(
                                    Finding.Part.TOOLS,
                                    KEY,
                                    checkout.at(file, 0),
                                    name + " is too large or cannot be read")));
        }
        List<String> lines =
                BoundedFile.text(file, BoundedFile.BY_HAND)
                        .map(text -> text.lines().toList())
                        .orElse(List.of());
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).replaceFirst("#.*", "").strip();
            if (!line.isEmpty()) {
                return Optional.of(asked(line, line, checkout.at(file, i + 1), name));
            }
        }
        return Optional.empty();
    }

    /**
     * What a place asks for, or that it is unknown when that is no version, range or name.
     *
     * @param written as the place writes it
     * @param version the same as nvm writes it
     */
    static Asked asked(String written, String version, Place place, String note) {
        return new Asked(
                finding(version, place, note), Tools.ask(written, place).stream().toList());
    }

    private static Finding finding(String version, Place place, String note) {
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
