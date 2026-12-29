package org.fuin.porelo.ecosystem.npm;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.fuin.porelo.ecosystem.shared.HostUrl;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.YamlText;
import org.jspecify.annotations.Nullable;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;

/** The registries a Yarn from 2 on takes packages from, by the checkout's and the home's file. */
final class YarnSettings {
    private static final String FILE = ".yarnrc.yml";
    private static final String SCRIPTS = "enableScripts";
    private static final String SERVER = "npmRegistryServer";
    private static final Set<String> SECRETS = Set.of("npmAuthToken", "npmAuthIdent");
    private static final String BUILT_IN = "https://registry.yarnpkg.com/";

    private record Registry(String written, Place at, String note) {}

    private final Reached reached;
    private final Map<String, Registry> registries = new LinkedHashMap<>();
    // Where a scope is set without a server of its own, and where its credential stands.
    private final Map<String, Place> scopes = new LinkedHashMap<>();
    private final Map<String, Place> credentials = new LinkedHashMap<>();
    private final Set<String> withCredential = new LinkedHashSet<>();

    private YarnSettings(Reached reached) {
        this.reached = reached;
    }

    /**
     * Names the registries set, the checkout's before the home's, else the built-in one.
     *
     * @return whether the checkout turns install scripts on or off, empty when it says neither
     */
    static Optional<Boolean> read(Checkout checkout, Reached reached) {
        YarnSettings settings = new YarnSettings(reached);
        // The checkout's alone: a task does not get the home's.
        Optional<Boolean> scripts = settings.file(checkout, checkout.file(FILE));
        settings.file(checkout, checkout.homeFile(FILE));
        settings.registries.putIfAbsent(
                "",
                new Registry(
                        BUILT_IN,
                        new Place("", 0, Origin.MACHINE),
                        "the registry Yarn uses unless told"));
        // Yarn takes such a scope from its own registry, not from the one set for the rest.
        settings.scopes.forEach(
                (scope, at) ->
                        settings.registries.putIfAbsent(
                                scope, new Registry(BUILT_IN, at, "the registry of @" + scope)));
        settings.credentials.forEach(
                (scope, at) -> {
                    Registry its = settings.registries.get(scope);
                    settings.credential(its == null ? BUILT_IN : its.written(), at);
                });
        settings.answer();
        return scripts;
    }

    private Optional<Boolean> file(Checkout checkout, Path file) {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        Node root;
        try {
            root = Lockfiles.yaml(file).root();
        } catch (IOException e) {
            reached.failure(
                    checkout.at(file, 0),
                    "cannot be read, so the registries it names are not known");
            return Optional.empty();
        }
        registry("", root, checkout, file, "a registry of Yarn's");
        YamlText.entries(YamlText.get(root, "npmScopes"))
                .forEach(
                        (scope, one) -> {
                            scopes.putIfAbsent(
                                    scope.getValue(), checkout.at(file, YamlText.line(scope)));
                            registry(
                                    scope.getValue(),
                                    one,
                                    checkout,
                                    file,
                                    "the registry of @" + scope.getValue());
                        });
        YamlText.entries(YamlText.get(root, "npmRegistries"))
                .forEach(
                        (name, one) ->
                                secret(one)
                                        .ifPresent(
                                                line ->
                                                        credential(
                                                                name.getValue(),
                                                                checkout.at(file, line))));
        String written = YamlText.scalar(YamlText.get(root, SCRIPTS));
        // On as well where it is set and not known from here, such as by a variable.
        return Optional.ofNullable(written)
                .map(value -> !value.equals("false") && !value.equals("0"));
    }

    private void registry(
            String scope, @Nullable Node node, Checkout checkout, Path file, String note) {
        if (YamlText.get(node, SERVER) instanceof ScalarNode server) {
            registries.putIfAbsent(
                    scope,
                    new Registry(
                            server.getValue(), checkout.at(file, YamlText.line(server)), note));
        }
        secret(node).ifPresent(line -> credentials.putIfAbsent(scope, checkout.at(file, line)));
    }

    // Only where it stands: what it says is never read.
    private static Optional<Integer> secret(@Nullable Node node) {
        return YamlText.entries(node).keySet().stream()
                .filter(key -> SECRETS.contains(key.getValue()))
                .map(YamlText::line)
                .findFirst();
    }

    private void credential(String registry, Place at) {
        Optional<String> plain =
                HostUrl.parse(registry.startsWith("//") ? "https:" + registry : registry)
                        .map(Registries::shown);
        if (plain.isEmpty()) {
            reached.remark(at, "a credential for a registry that is named by no plain address");
            return;
        }
        withCredential.add(plain.get());
        reached.add(Registries.credential(plain.get(), at));
    }

    private void answer() {
        for (Registry one : List.copyOf(registries.values())) {
            Optional<HostUrl> url = reached.address(one.written(), one.at(), one.note());
            boolean asksForLogin =
                    url.map(Registries::shown)
                            .filter(shown -> withCredential.stream().anyMatch(shown::startsWith))
                            .isPresent();
            if (asksForLogin && !one.at().file().isEmpty()) {
                reached.failure(
                        one.at(),
                        one.note()
                                + " has a credential, and a Yarn from 2 on takes its registries from"
                                + " no file a task gets: Porelo cannot serve it through its broker"
                                + " yet, so the build is refused there if the registry asks for a"
                                + " login");
            }
        }
    }
}
