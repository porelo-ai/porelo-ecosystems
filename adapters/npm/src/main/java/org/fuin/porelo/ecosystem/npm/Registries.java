package org.fuin.porelo.ecosystem.npm;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.HostUrl;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.YamlText;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;

/**
 * The registries npm, pnpm and Yarn 1 take packages from: which setting counts, what of it a task
 * reaches through the broker, and where a credential is set, by its registry alone.
 */
final class Registries {
    private static final String DEFAULT = "registry";
    private static final String OF_SCOPE = ":registry";
    static final String NPMJS_HOST = "registry.npmjs.org";
    private static final String NPMJS = "https://" + NPMJS_HOST + "/";
    private static final String YARNPKG = "https://registry.yarnpkg.com/";

    // The registry a credential is for, up to the last colon; what follows says of which kind.
    private static final Pattern CREDENTIAL =
            Pattern.compile("//(.+):(?:_[A-Za-z]+|username|tokenHelper|certfile|keyfile)");
    // What a Porelo repository's address may be.
    private static final Pattern DECLARABLE = Pattern.compile("https://[A-Za-z0-9.:/_~+@-]+");
    private static final Pattern DOTS = Pattern.compile("/\\.{1,2}(/|$)");
    private static final Pattern SCOPE = Pattern.compile(NpmExtension.SCOPE);
    private static final int LONGEST_NAME = 60;

    // The global file of an npm lies beside its Node; Debian's, Ubuntu's and Fedora's move theirs.
    private static final String OF_PACKAGED_NPM = "/etc/npmrc";
    private static final List<String> BESIDE_NODE =
            List.of("/usr/local/etc/npmrc", "/usr/etc/npmrc");

    private static final String PAST_THE_BROKER =
            "this registry asks for a login, and installing from it in a task does not work yet:"
                    + " what it says of a package names the archive's address at the registry"
                    + " itself, which the tool asks past Porelo's broker and without the login";

    /**
     * What the settings say of an installation beside its registries.
     *
     * @param noScripts whether the checkout turns install scripts off
     * @param ownDefault whether a file sets the default registry
     */
    record Settings(boolean noScripts, boolean ownDefault) {}

    private final Reached reached;
    private final Finding manager;
    private final Map<String, Npmrc.Setting> effective = new LinkedHashMap<>();
    private final Set<String> credentials = new LinkedHashSet<>();
    private boolean noScripts;

    private Registries(Finding manager, Reached reached) {
        this.manager = manager;
        this.reached = reached;
    }

    /**
     * Reads the settings of a checkout, the person and the machine, the first that sets a registry
     * counting, as npm and pnpm take them.
     *
     * @param manager the package manager asked for
     */
    static Settings read(Checkout checkout, Finding manager, Reached reached) {
        // A Yarn from 2 on reads none of these files.
        if (ManagerNeed.isModernYarn(manager)) {
            return new Settings(false, false);
        }
        Registries registries = new Registries(manager, reached);
        registries.workspace(checkout);
        registries.take(Npmrc.read(checkout, checkout.file(".npmrc"), reached));
        registries.take(Npmrc.read(checkout, checkout.homeFile(".npmrc"), reached));
        for (String file : registries.global()) {
            registries.take(Npmrc.read(checkout, Path.of(file), reached));
        }
        boolean yarn = ManagerNeed.is(manager, ManagerNeed.YARN);
        if (yarn) {
            // Its own file, which every .npmrc comes before.
            registries.take(Npmrc.readYarn(checkout, checkout.file(".yarnrc"), reached));
            registries.take(Npmrc.readYarn(checkout, checkout.homeFile(".yarnrc"), reached));
        }
        boolean ownDefault = registries.effective.containsKey(DEFAULT);
        registries.effective.putIfAbsent(
                DEFAULT,
                new Npmrc.Setting(yarn ? YARNPKG : NPMJS, new Place("", 0, Origin.MACHINE)));
        registries.answer(Files.isRegularFile(checkout.file(Lockfiles.PNPM)));
        return new Settings(registries.noScripts, ownDefault);
    }

    // A pnpm from 11 on and nub read no global file.
    private List<String> global() {
        if (ManagerNeed.is(manager, ManagerNeed.NUB)
                || ManagerNeed.isFrom(manager, ManagerNeed.PNPM, "11.0.0")) {
            return List.of();
        }
        List<String> files = new ArrayList<>(BESIDE_NODE);
        if (!ManagerNeed.is(manager, ManagerNeed.PNPM)
                && !ManagerNeed.is(manager, ManagerNeed.YARN)) {
            files.add(OF_PACKAGED_NPM);
        }
        return files;
    }

    private void take(Map<String, Npmrc.Setting> settings) {
        settings.forEach(
                (key, setting) -> {
                    boolean ours = setting.at().origin() == Origin.CHECKOUT;
                    Matcher credential = CREDENTIAL.matcher(key);
                    if (credential.matches()) {
                        namedCredential(credential.group(1), setting.at());
                    } else if (key.equals("ignore-scripts") && ours) {
                        noScripts = setting.value().equals("true");
                    } else if (key.equals(DEFAULT)
                            || key.startsWith("@") && key.endsWith(OF_SCOPE)) {
                        effective.putIfAbsent(key, setting);
                    }
                });
    }

    // pnpm's own file, which it reads before any .npmrc, for its registries from 10 on.
    private void workspace(Checkout checkout) {
        Path file = checkout.file("pnpm-workspace.yaml");
        if (!ManagerNeed.isFrom(manager, ManagerNeed.PNPM, "10.0.0")
                || !Files.isRegularFile(file)) {
            return;
        }
        Node root;
        try {
            root = Lockfiles.yaml(file).root();
        } catch (IOException e) {
            reached.failure(
                    checkout.at(file, 0),
                    "cannot be read, so the registries it names are not known");
            return;
        }
        Map<String, Npmrc.Setting> settings = new LinkedHashMap<>();
        YamlText.entries(YamlText.get(root, "registries"))
                .forEach(
                        (name, value) ->
                                put(
                                        settings,
                                        name.getValue().equals("default")
                                                ? DEFAULT
                                                : name.getValue() + OF_SCOPE,
                                        value,
                                        checkout,
                                        file));
        Node plain = YamlText.get(root, DEFAULT);
        if (plain != null && ManagerNeed.isFrom(manager, ManagerNeed.PNPM, "11.0.0")) {
            put(settings, DEFAULT, plain, checkout, file);
        }
        take(settings);
    }

    private static void put(
            Map<String, Npmrc.Setting> settings,
            String key,
            Node value,
            Checkout checkout,
            Path file) {
        if (value instanceof ScalarNode text) {
            settings.put(
                    key,
                    new Npmrc.Setting(text.getValue(), checkout.at(file, YamlText.line(value))));
        }
    }

    private void namedCredential(String registry, Place at) {
        Optional<String> plain = HostUrl.parse("https://" + registry).map(Registries::shown);
        if (plain.isEmpty()) {
            reached.remark(at, "a credential for a registry that is named by no plain address");
            return;
        }
        credentials.add(plain.get());
        reached.add(credential(plain.get(), at));
    }

    /** Names a credential by the registry it is for, never by what it is. */
    static Finding credential(String registry, Place at) {
        return Answers.rule(
                "credential." + registry,
                registry,
                at,
                "a credential for this registry; its value is not read");
    }

    /** A registry's address without its scheme, as its credentials are named. */
    static String shown(HostUrl url) {
        String address = url.url().replaceFirst("^[^:]+://", "");
        return address.endsWith("/") ? address : address + "/";
    }

    private void answer(boolean pnpmLock) {
        // The default registry's address, once the task's own settings name it.
        String byDefault = "";
        Map<String, Set<String>> scopes = new LinkedHashMap<>();
        Map<String, Place> places = new LinkedHashMap<>();
        for (Map.Entry<String, Npmrc.Setting> one : effective.entrySet()) {
            boolean isDefault = one.getKey().equals(DEFAULT);
            String scope = one.getKey().replaceFirst(OF_SCOPE + "$", "");
            Place at = one.getValue().at();
            String note = isDefault ? "the registry" : "the registry of " + scope;
            Optional<HostUrl> url =
                    reached.address(
                            one.getValue().value(),
                            at,
                            at.file().isEmpty() ? "the registry its tool uses unless told" : note);
            if (url.isEmpty()) {
                continue;
            }
            if (at.origin() == Origin.CHECKOUT) {
                if (hasCredential(url.get())) {
                    reached.failure(
                            at,
                            note
                                    + " has a credential, and stands in the checkout's own file,"
                                    + " which the tool reads before the one a task gets: Porelo"
                                    + " cannot serve it through its broker yet, so the build is"
                                    + " refused there if the registry asks for a login");
                }
                continue;
            }
            if (!pnpmLock || !isOfPnpmsLock()) {
                pastTheBroker(url.get(), at);
            }
            if (!isDeclarable(url.get().url()) || !isDefault && !SCOPE.matcher(scope).matches()) {
                reached.failure(
                        at,
                        note
                                + " has an address or a name that no Porelo repository can have,"
                                + " so it is not declared for the task");
            } else if (isDefault) {
                byDefault = url.get().url();
                places.putIfAbsent(byDefault, at);
            } else {
                scopes.computeIfAbsent(url.get().url(), k -> new LinkedHashSet<>()).add(scope);
                places.putIfAbsent(url.get().url(), at);
            }
        }
        declare(byDefault, scopes, places);
    }

    // Deleted whole, with its one call, once the broker answers for the addresses in the metadata.
    private void pastTheBroker(HostUrl url, Place at) {
        if (!at.file().isEmpty() && hasCredential(url)) {
            reached.failure(at, PAST_THE_BROKER);
        }
    }

    // These two make an archive's address from the registry's, where that lockfile names none.
    private boolean isOfPnpmsLock() {
        return ManagerNeed.is(manager, ManagerNeed.PNPM)
                || ManagerNeed.is(manager, ManagerNeed.NUB);
    }

    private boolean hasCredential(HostUrl registry) {
        String address = shown(registry);
        return credentials.stream().anyMatch(address::startsWith);
    }

    private static boolean isDeclarable(String url) {
        return DECLARABLE.matcher(url).matches() && !DOTS.matcher(url).find();
    }

    // One repository for each address, so that none is declared twice.
    private void declare(
            String byDefault, Map<String, Set<String>> scopes, Map<String, Place> places) {
        Set<String> names = new LinkedHashSet<>();
        if (!byDefault.isEmpty()) {
            names.add(NpmExtension.DEFAULT_NAME);
            repository(NpmExtension.DEFAULT_NAME, byDefault, places);
            // It serves such a scope already, unless the checkout sets another default.
            scopes.remove(byDefault);
        }
        scopes.forEach(
                (url, served) -> {
                    String name = name(served.iterator().next(), names);
                    names.add(name);
                    repository(name, url, places);
                    reached.add(
                            Answers.rule(
                                    "extension." + NpmExtension.SCOPES + "." + name,
                                    String.join(",", served),
                                    place(places, url),
                                    "the scopes the registry " + name + " serves"));
                });
    }

    private void repository(String name, String url, Map<String, Place> places) {
        reached.add(
                Answers.rule(
                        "repository." + name,
                        url,
                        place(places, url),
                        "the registry " + name + " as a task's settings name it"));
    }

    private static Place place(Map<String, Place> places, String url) {
        return places.getOrDefault(url, new Place("", 0, Origin.MACHINE));
    }

    // A repository's name takes no dot, and two scopes may differ in one alone.
    private static String name(String scope, Set<String> taken) {
        String plain = scope.substring(1).replaceAll("[^A-Za-z0-9_-]", "-");
        String base = plain.substring(0, Math.min(plain.length(), LONGEST_NAME));
        String name = base;
        for (int i = 2; taken.contains(name) || name.equals(NpmExtension.DEFAULT_NAME); i++) {
            name = base + "-" + i;
        }
        return name;
    }
}
