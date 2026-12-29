package org.fuin.porelo.ecosystem.npm;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Asked;
import org.fuin.porelo.ecosystem.shared.JsonNode;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Tools;
import org.fuin.porelo.ecosystem.shared.YamlText;
import org.jspecify.annotations.Nullable;
import org.yaml.snakeyaml.nodes.Node;

/**
 * Which package manager a checkout asks for, answered as its name and, after a blank, the version
 * or range asked.
 */
final class ManagerNeed {
    static final String KEY = "package-manager";

    /** Whose lockfile is known, and no more of it. */
    static final String BUN = "bun";

    /**
     * What a checkout asks of its package manager.
     *
     * @param name the manager as the checkout names it, empty when no file names one readably
     * @param asked what it asks of it
     */
    record Manager(String name, Asked asked) {
        private static final Map<String, String> SHOWN =
                Map.of(NPM, "npm", PNPM, "pnpm", YARN, "Yarn", NUB, "nub", BUN, "Bun");

        Finding finding() {
            return asked.finding();
        }

        /** The tool, before its version is looked up; npm alone comes with Node. */
        Tool tool() {
            String shown = SHOWN.get(name);
            String unlisted = name.isEmpty() ? "package manager" : name;
            String failure =
                    finding().unknown()
                            ? finding().file() + ": " + finding().note()
                            : Tools.NOT_LOOKED_UP;
            return Tools.tool(
                    shown == null ? KEY : name,
                    shown == null ? unlisted : shown,
                    "",
                    failure,
                    asked.asks(),
                    List.of());
        }
    }

    /** Without a version: the npm that comes with Node. */
    static final String NPM = "npm";

    static final String YARN = "yarn";
    static final String PNPM = "pnpm";
    static final String NUB = "nub";

    /** The first Yarn that reads no {@code .npmrc} and is published under another name. */
    static final String MODERN_YARN = "2.0.0";

    /**
     * The registry's package of each manager known. A name that is not here is never looked up: the
     * registry's package of that name may be anyone's, as {@code nub} is.
     */
    static final Map<String, String> PACKAGES =
            Map.of(NPM, NPM, PNPM, PNPM, YARN, YARN, NUB, "@nubjs/nub");

    // A digest may follow, as corepack writes it.
    private static final Pattern NAMED = Pattern.compile("(@?[^@\\s]+)@([^+]*)(\\+.*)?");
    private static final String NOT_EXACT =
            "; no exact version is named, so the newest stable one that fits is taken";

    private ManagerNeed() {}

    static Manager of(Checkout checkout) {
        Manager named = named(checkout);
        // A manager refuses a project whose engines leave it out, whoever names it.
        Optional<JsonNode> limit = checkout.manifest().at("engines", named.name());
        return new Manager(
                named.name(),
                new Asked(
                        named.finding(),
                        Stream.concat(
                                        named.asked().asks().stream(),
                                        limit.stream()
                                                .flatMap(
                                                        one ->
                                                                Tools.ask(
                                                                        one.text().orElse(""),
                                                                        checkout.inManifest(one))
                                                                        .stream()))
                                .distinct()
                                .toList()));
    }

    private static Manager named(Checkout checkout) {
        JsonNode manifest = checkout.manifest();
        Optional<JsonNode> named = manifest.at("packageManager");
        if (named.isPresent()) {
            Matcher parts = NAMED.matcher(named.get().text().orElse("").strip());
            Place at = checkout.inManifest(named.get());
            return parts.matches()
                    ? known(parts.group(1), parts.group(2), at, "packageManager")
                    : unknown("", at, "packageManager names no manager with a version");
        }
        Optional<JsonNode> dev = oneOrMore(manifest.at("devEngines", "packageManager")).findFirst();
        Optional<JsonNode> name = dev.flatMap(one -> one.at("name"));
        if (name.isPresent()) {
            String version =
                    dev.flatMap(one -> one.at("version")).flatMap(JsonNode::text).orElse("");
            Manager lock = ofLock(checkout);
            // A lockfile of that manager's says more than its bare name.
            if (version.isBlank()
                    && lock.finding().value().startsWith(name.get().text().orElse("") + " ")) {
                return lock;
            }
            return known(
                    name.get().text().orElse(""),
                    version,
                    checkout.inManifest(name.get()),
                    "devEngines.packageManager");
        }
        return ofLock(checkout);
    }

    /** Whether what was asked is a Yarn from 2 on. */
    static boolean isModernYarn(Finding manager) {
        return isFrom(manager, YARN, MODERN_YARN);
    }

    /** Whether what was asked is a Yarn that runs no install script unless told to. */
    static boolean isYarnWithoutScripts(Finding manager) {
        return isFrom(manager, YARN, "4.14.0");
    }

    /** Whether what was asked is this manager. */
    static boolean is(Finding manager, String name) {
        return manager.value().split(" ", 2)[0].equals(name);
    }

    /** Whether what was asked is this manager in this version or a newer one. */
    static boolean isFrom(Finding manager, String name, String version) {
        String[] parts = manager.value().split(" ", 2);
        return parts[0].equals(name)
                && (parts.length < 2 || !VersionRange.of(parts[1]).endsBelow(version));
    }

    /** A value that may be written alone or as an array of several. */
    static Stream<JsonNode> oneOrMore(Optional<JsonNode> node) {
        return node.stream().flatMap(one -> one.isArray() ? one.items().stream() : Stream.of(one));
    }

    private static Manager ofLock(Checkout checkout) {
        Path pnpm = checkout.file(Lockfiles.PNPM);
        if (Files.isRegularFile(pnpm)) {
            return ofPnpm(checkout, pnpm);
        }
        Path yarn = checkout.file(Lockfiles.YARN);
        if (Files.isRegularFile(yarn)) {
            return ofYarn(checkout, yarn);
        }
        for (String name : List.of("bun.lock", "bun.lockb")) {
            if (Files.isRegularFile(checkout.file(name))) {
                return unknown(
                        BUN,
                        checkout.at(checkout.file(name), 0),
                        "a lockfile of Bun, a package manager this adapter does not know, so none"
                                + " is installed for it");
            }
        }
        return new Manager(
                NPM,
                new Asked(
                        Answers.tool(
                                KEY,
                                NPM,
                                checkout.at(checkout.file(Checkout.MANIFEST), 1),
                                "no other package manager is named: Node's own npm"),
                        List.of()));
    }

    private static Manager ofPnpm(Checkout checkout, Path file) {
        Node version = null;
        try {
            version = YamlText.get(Lockfiles.pnpmLock(file).root(), "lockfileVersion");
        } catch (IOException e) {
            // Said below: a file that cannot be read names no version.
        }
        String written = String.valueOf(YamlText.scalar(version));
        // The pnpm that writes this version of the file; a newer one would write it anew.
        String range =
                switch (written.split("\\.")[0]) {
                    case "5" ->
                            written.equals("5.4")
                                    ? "7"
                                    : written.equals("5.3") ? "6" : "3 || 4 || 5";
                    case "6" -> "8";
                    case "9" -> ">=9";
                    default -> "";
                };
        if (range.isEmpty()) {
            return unknown(
                    PNPM,
                    checkout.at(file, lineOf(version)),
                    "the lockfile is of no version this adapter knows a pnpm for");
        }
        return inLock(checkout, PNPM, range, checkout.at(file, lineOf(version)));
    }

    private static Manager ofYarn(Checkout checkout, Path file) {
        if (!Lockfiles.isModernYarn(file)) {
            return inLock(checkout, YARN, "1", checkout.at(file, 1));
        }
        Node version = null;
        try {
            version = YamlText.get(Lockfiles.yaml(file).root(), "__metadata", "version");
        } catch (IOException e) {
            // Said below: a file that cannot be read names no version.
        }
        String written = String.valueOf(YamlText.scalar(version));
        // Each Yarn takes the form it writes alone, once it may not change the file.
        String range =
                switch (written) {
                    case "4" -> "2";
                    case "5" -> "3.1";
                    case "6" -> ">=3.2 <4";
                    // 4.0 wrote it too, with digests no later one takes.
                    case "8" -> ">=4.1 <4.14";
                    case "9" -> "4.14";
                    case "10" -> ">=4.15";
                    default -> "";
                };
        if (range.isEmpty()) {
            return unknown(
                    YARN,
                    checkout.at(file, lineOf(version)),
                    "the lockfile is of no version this adapter knows a Yarn for");
        }
        return inLock(checkout, YARN, range, checkout.at(file, lineOf(version)));
    }

    private static int lineOf(@Nullable Node node) {
        return node == null ? 0 : YamlText.line(node);
    }

    // A manager refuses a project whose engines leave it out, so both limits hold.
    private static Manager inLock(Checkout checkout, String name, String range, Place at) {
        String engines = checkout.manifest().at("engines", name).flatMap(JsonNode::text).orElse("");
        String both = VersionRange.both(range, engines);
        String note =
                "a lockfile of " + name + "'s, which need not be what the project is built with";
        if (!isRange(both)) {
            return known(name, range, at, note);
        }
        return new Manager(
                name,
                new Asked(
                        known(name, both, at, note).finding(),
                        Tools.ask(range, at).stream().toList()));
    }

    private static Manager known(String name, String version, Place at, String note) {
        if (!PACKAGES.containsKey(name)) {
            Finding none =
                    unknown(
                                    name,
                                    at,
                                    note
                                            + " names a package manager this adapter does not"
                                            + " know, so none is installed for it")
                            .finding();
            return new Manager(name, new Asked(none, Tools.ask(version, at).stream().toList()));
        }
        String asked = version.strip();
        if (!isRange(asked)) {
            return unknown(name, at, note + " names " + name + " in no version or range");
        }
        return new Manager(
                name,
                new Asked(
                        Answers.tool(
                                KEY,
                                (name + " " + asked).strip(),
                                at,
                                VersionRange.isExact(asked) ? note : note + NOT_EXACT),
                        Tools.ask(asked, at).stream().toList()));
    }

    private static boolean isRange(String written) {
        try {
            VersionRange.of(written);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static Manager unknown(String name, Place at, String note) {
        return new Manager(
                name, new Asked(Answers.unknown(Finding.Part.TOOLS, KEY, at, note), List.of()));
    }
}
