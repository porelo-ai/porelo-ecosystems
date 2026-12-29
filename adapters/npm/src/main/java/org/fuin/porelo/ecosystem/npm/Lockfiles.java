package org.fuin.porelo.ecosystem.npm;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.HostUrl;
import org.fuin.porelo.ecosystem.shared.JsonNode;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.YamlText;
import org.jspecify.annotations.Nullable;
import org.yaml.snakeyaml.nodes.Node;

/**
 * What the lockfiles and the manifest say of the packages installed: the addresses they come from,
 * which of them compile an addon, and which run a script that may fetch more.
 */
final class Lockfiles {
    static final String PNPM = "pnpm-lock.yaml";
    static final String YARN = "yarn.lock";

    private static final List<String> OF_NPM = List.of("npm-shrinkwrap.json", "package-lock.json");

    // Several times the largest seen; a tree of nodes takes some thirty times its text.
    private static final int MOST_YAML = 16 * 1024 * 1024;

    private static final String A_PACKAGE = "a package the lockfile names";
    private static final List<String> RELEASES =
            List.of("github.com", "release-assets.githubusercontent.com");

    /** The hosts an install script fetches from, which no lockfile names. */
    private static final Map<String, List<String>> SCRIPTS =
            Map.of(
                    "cypress",
                    List.of("download.cypress.io", "cdn.cypress.io"),
                    "puppeteer",
                    List.of("storage.googleapis.com"),
                    "electron",
                    RELEASES,
                    "prebuild-install",
                    RELEASES,
                    "re2",
                    RELEASES,
                    "sqlite3",
                    RELEASES);

    /** What compiles an addon with node-gyp. */
    static final Set<String> NATIVE = Set.of("node-gyp", "node-addon-api", "nan");

    // pnpm's key of a package: x@1.0.0, before that /x@1.0.0 and /x/1.0.0.
    private static final Pattern PNPM_KEY = Pattern.compile("/?((?:@[^/@]+/)?[^/@]+)[@/].*");
    // Yarn's: x@^1.0.0 or x@npm:^1.0.0, several divided by commas.
    private static final Pattern YARN_KEY = Pattern.compile("\"?((?:@[^/@]+/)?[^/@\"]+)@.*");
    private static final Pattern YARN_1_RESOLVED =
            Pattern.compile("\\s+resolved \"?([^\"\\s]+)\"?");
    private static final Pattern ARCHIVE = Pattern.compile("__archiveUrl=([^&#]+)");
    private static final Pattern URL = Pattern.compile("[a-z][a-z+]*://.*");

    private final Checkout checkout;
    private final Reached reached;
    private final boolean noScripts;
    // npm takes what the lockfile has from there from the default registry set.
    private final boolean notFromNpmjs;
    private final Set<String> said = new HashSet<>();
    private final Set<String> refused = new HashSet<>();
    // Those a Yarn from 2 on runs the script of, whatever holds for the rest.
    private final Set<String> let = new HashSet<>();
    private @Nullable Place addon;

    private Lockfiles(Checkout checkout, Reached reached, boolean noScripts, boolean notFromNpmjs) {
        this.checkout = checkout;
        this.reached = reached;
        this.noScripts = noScripts;
        this.notFromNpmjs = notFromNpmjs;
    }

    /**
     * Reads the manifest and every lockfile there is.
     *
     * @param manager the package manager asked for
     * @param settings what its settings say
     * @return where a package that compiles an addon is named, if one is
     */
    static Optional<Place> read(
            Checkout checkout, Finding manager, Registries.Settings settings, Reached reached) {
        Lockfiles locks =
                new Lockfiles(
                        checkout,
                        reached,
                        settings.noScripts(),
                        settings.ownDefault() && ManagerNeed.is(manager, ManagerNeed.NPM));
        if (ManagerNeed.isModernYarn(manager)) {
            locks.dependenciesMeta();
        }
        locks.manifest();
        // npm reads the first of its two alone.
        OF_NPM.stream()
                .map(checkout::file)
                .filter(Files::isRegularFile)
                .findFirst()
                .ifPresent(file -> locks.guarded(file, locks::npm));
        locks.guarded(checkout.file(PNPM), locks::pnpm);
        locks.guarded(checkout.file(YARN), locks::yarn);
        return Optional.ofNullable(locks.addon);
    }

    // Which packages' scripts package.json turns on or off for Yarn, by "built".
    private void dependenciesMeta() {
        checkout.manifest().at("dependenciesMeta").stream()
                .flatMap(all -> all.members().entrySet().stream())
                .forEach(
                        one -> {
                            String key = one.getKey();
                            // One version alone may be meant: name@1.0.0.
                            int version = key.indexOf('@', 1);
                            Optional<JsonNode> built = one.getValue().at("built");
                            if (built.filter(JsonNode::isTrue).isPresent()) {
                                let.add(version < 0 ? key : key.substring(0, version));
                            } else if (built.isPresent() && version < 0) {
                                refused.add(key);
                            }
                        });
    }

    // What package.json itself names: without a lockfile, all there is.
    private void manifest() {
        checkout.manifest().at("allowScripts").stream()
                .flatMap(all -> all.members().entrySet().stream())
                .forEach(
                        one -> {
                            String key = one.getKey();
                            // One version alone may be meant: name@1.0.0.
                            int version = key.indexOf('@', 1);
                            if (one.getValue().isTrue()) {
                                script(
                                        version < 0 ? key : key.substring(0, version),
                                        checkout.inManifest(one.getValue()));
                            } else if (version < 0) {
                                refused.add(key);
                            }
                        });
        checkout.dependencies().forEach((name, at) -> named(name, at, false));
    }

    /** A YAML file of the checkout's or the person's. */
    static YamlText yaml(Path file) throws IOException {
        return YamlText.parse(text(file, MOST_YAML));
    }

    /**
     * The project's own lock in pnpm's lockfile, on the lines it stands on. From pnpm 11 on another
     * document may stand before it, for pnpm itself and what its settings need.
     */
    static YamlText pnpmLock(Path file) throws IOException {
        List<String> lines = text(file, MOST_YAML).lines().toList();
        int own = lines.lastIndexOf("---");
        return YamlText.parse(
                own < 0
                        ? String.join("\n", lines)
                        : "\n".repeat(own) + String.join("\n", lines.subList(own, lines.size())));
    }

    /** Whether a {@code yarn.lock} is of a Yarn from 2 on, which writes it as YAML. */
    static boolean isModernYarn(Path file) {
        return BoundedFile.text(file, BoundedFile.LOCK)
                .filter(text -> text.lines().anyMatch(line -> line.equals("__metadata:")))
                .isPresent();
    }

    private interface Reader {
        void read(Path file) throws IOException;
    }

    private void guarded(Path file, Reader reader) {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            reader.read(file);
        } catch (IOException e) {
            reached.failure(
                    checkout.at(file, 0),
                    "the lockfile cannot be read ("
                            + e.getMessage()
                            + "), so the hosts and addons it names are not known");
        }
    }

    private static String text(Path file, int most) throws IOException {
        return BoundedFile.text(file, most)
                .orElseThrow(() -> new IOException("too large, or not to be read"));
    }

    private void npm(Path file) throws IOException {
        JsonNode root = JsonNode.parse(text(file, BoundedFile.LOCK));
        Optional<JsonNode> packages = root.at("packages");
        if (packages.isPresent()) {
            packages.get()
                    .members()
                    .forEach(
                            (path, one) -> {
                                int last = path.lastIndexOf("node_modules/");
                                if (last >= 0) {
                                    npmPackage(
                                            path.substring(last + "node_modules/".length()),
                                            one,
                                            file);
                                }
                            });
        } else {
            nested(root, file);
        }
    }

    // The first form of the file, whose packages lie in one another; as deep as the reader allows.
    private void nested(JsonNode in, Path file) {
        in.at("dependencies").stream()
                .flatMap(all -> all.members().entrySet().stream())
                .forEach(
                        one -> {
                            npmPackage(one.getKey(), one.getValue(), file);
                            nested(one.getValue(), file);
                        });
    }

    private void npmPackage(String name, JsonNode one, Path file) {
        // One bundled comes within another's archive, and npm carries a node-gyp of its own so.
        if (is(one, "inBundle") || is(one, "bundled") || is(one, "link")) {
            return;
        }
        Place at = checkout.at(file, one.line());
        for (String key : List.of("resolved", "version")) {
            one.at(key)
                    .filter(node -> node.text().filter(this::isFetched).isPresent())
                    .ifPresent(
                            node ->
                                    reached.address(
                                            node.text().orElseThrow(),
                                            checkout.at(file, node.line()),
                                            A_PACKAGE));
        }
        List<String> systems =
                one.at("os").stream()
                        .flatMap(os -> os.items().stream())
                        .flatMap(os -> os.text().stream())
                        .toList();
        named(name, at, is(one, "hasInstallScript") && runsOnLinux(systems));
    }

    private boolean isFetched(String address) {
        return URL.matcher(address).matches()
                && !(notFromNpmjs
                        && HostUrl.parse(address)
                                .filter(url -> url.host().equals(Registries.NPMJS_HOST))
                                .isPresent());
    }

    private static boolean is(JsonNode node, String key) {
        return node.at(key).filter(JsonNode::isTrue).isPresent();
    }

    private static boolean runsOnLinux(List<String> systems) {
        return !systems.contains("!linux")
                && (systems.contains("linux") || systems.stream().allMatch(s -> s.startsWith("!")));
    }

    private void pnpm(Path file) throws IOException {
        Node root = pnpmLock(file).root();
        YamlText.entries(YamlText.get(root, "packages"))
                .forEach(
                        (key, one) -> {
                            for (String part : List.of("tarball", "repo")) {
                                address(YamlText.get(one, "resolution", part), file);
                            }
                            List<String> systems =
                                    YamlText.items(YamlText.get(one, "os")).stream()
                                            .map(os -> String.valueOf(YamlText.scalar(os)))
                                            .toList();
                            boolean script =
                                    "true"
                                                    .equals(
                                                            YamlText.scalar(
                                                                    YamlText.get(
                                                                            one, "requiresBuild")))
                                            && runsOnLinux(systems);
                            named(PNPM_KEY, key.getValue(), at(key, file), script);
                        });
    }

    private void yarn(Path file) throws IOException {
        if (isModernYarn(file)) {
            YamlText.entries(yaml(file).root())
                    .forEach(
                            (key, one) -> {
                                Node resolution = YamlText.get(one, "resolution");
                                String written = YamlText.scalar(resolution);
                                if (resolution != null && written != null) {
                                    resolved(written, at(resolution, file));
                                }
                                named(YARN_KEY, key.getValue(), at(key, file), false);
                            });
            return;
        }
        List<String> lines = text(file, BoundedFile.LOCK).lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            Place at = checkout.at(file, i + 1);
            Matcher resolved = YARN_1_RESOLVED.matcher(line);
            if (resolved.matches()) {
                reached.address(resolved.group(1), at, A_PACKAGE);
            } else if (line.endsWith(":") && !line.startsWith(" ") && !line.startsWith("#")) {
                named(YARN_KEY, line, at, false);
            }
        }
    }

    // What follows the package's name: an address, or a version with the archive's address.
    private void resolved(String locator, Place at) {
        Matcher archive = ARCHIVE.matcher(locator);
        String address = locator.substring(locator.indexOf('@', 1) + 1);
        if (archive.find()) {
            try {
                address = URLDecoder.decode(archive.group(1), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                address = archive.group(1);
            }
        }
        if (URL.matcher(address).matches()) {
            reached.address(address, at, A_PACKAGE);
        }
    }

    private Place at(Node node, Path file) {
        return checkout.at(file, YamlText.line(node));
    }

    private void address(@Nullable Node node, Path file) {
        String written = YamlText.scalar(node);
        // A file: of the checkout's own is no address, and Reached passes it by.
        if (node != null && written != null) {
            reached.address(written, at(node, file), A_PACKAGE);
        }
    }

    private void named(Pattern keys, String key, Place at, boolean script) {
        Matcher name = keys.matcher(key);
        if (name.matches()) {
            named(name.group(1), at, script);
        }
    }

    private void named(String name, Place at, boolean script) {
        if (NATIVE.contains(name) && addon == null) {
            addon = at;
        }
        if (script || SCRIPTS.containsKey(name)) {
            script(name, at);
        }
    }

    private void script(String name, Place at) {
        if (!let.contains(name) && (noScripts || refused.contains(name))) {
            return;
        }
        List<String> hosts = SCRIPTS.get(name);
        if (hosts != null) {
            hosts.forEach(
                    host -> reached.host(host, at, name + " fetches from it when it is installed"));
        } else if (said.add(name)) {
            reached.remark(
                    at,
                    name
                            + " runs a script when it is installed; a host it fetches from is"
                            + " named in no file here");
        }
    }
}
