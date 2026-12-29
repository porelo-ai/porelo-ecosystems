package org.fuin.porelo.ecosystem.flutter;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.HostUrl;
import org.fuin.porelo.ecosystem.shared.JsonNode;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Unplaced;

/** The hosts the person's pub holds a token for, never a token. */
final class PubTokens {
    private final Map<String, Place> hosts;
    private final List<Unplaced> unplaced;

    private PubTokens(Map<String, Place> hosts, List<Unplaced> unplaced) {
        this.hosts = hosts;
        this.unplaced = unplaced;
    }

    /** Where pub keeps its tokens under a home. */
    static Path file(Path home) {
        return home.resolve(".config/dart/pub-tokens.json");
    }

    static PubTokens read(Path home, FilePlaces places) {
        Path file = file(home);
        Optional<String> text = BoundedFile.text(file, BoundedFile.BY_HAND);
        if (text.isEmpty()) {
            return BoundedFile.unreadable(file, BoundedFile.BY_HAND)
                    ? notRead(places.of(file, 1))
                    : new PubTokens(Map.of(), List.of());
        }
        Map<String, Place> hosts = new HashMap<>();
        try {
            for (JsonNode one :
                    JsonNode.parse(text.get())
                            .at("hosted")
                            .map(JsonNode::items)
                            .orElse(List.of())) {
                one.at("url")
                        .flatMap(JsonNode::text)
                        .flatMap(HostUrl::parse)
                        .ifPresent(
                                url -> hosts.putIfAbsent(url.host(), places.of(file, one.line())));
            }
        } catch (IOException e) {
            return notRead(places.of(file, 1));
        }
        return new PubTokens(hosts, List.of());
    }

    private static PubTokens notRead(Place at) {
        String note =
                "pub's token store is not read, so a package host that needs a token is not named";
        return new PubTokens(Map.of(), List.of(Unplaced.failure(note, at)));
    }

    /** Where the token for a host stands. */
    Optional<Place> of(String host) {
        return Optional.ofNullable(hosts.get(host));
    }

    List<Unplaced> unplaced() {
        return unplaced;
    }
}
