package org.fuin.porelo.ecosystem.flutter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.HostUrl;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Unplaced;
import org.fuin.porelo.ecosystem.shared.YamlText;
import org.jspecify.annotations.Nullable;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;

/** The hosts pub fetches a checkout's packages from; of an address only its host is answered. */
final class PackageHosts {
    private static final String LOCK = "pubspec.lock";
    // It serves the archives itself.
    private static final String PUB = "pub.dev";
    // Its name before, which pub reads as the one above.
    private static final String PUB_BEFORE = "pub.dartlang.org";
    // The second is where the first redirects a release's files.
    private static final List<String> RELEASES =
            List.of("github.com", "release-assets.githubusercontent.com");
    private static final Pattern NAME =
            Pattern.compile("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+");
    // Git's short form of an ssh address, which is no URL.
    private static final Pattern SCP = Pattern.compile("(?:[^/@:]+@)?([^/@:]{2,}):(?!//).*");

    private final FilePlaces places;
    private final PubTokens tokens;
    private final Map<String, Finding> findings = new LinkedHashMap<>();
    private final Set<Unplaced> unplaced = new LinkedHashSet<>();

    PackageHosts(FilePlaces places, PubTokens tokens) {
        this.places = places;
        this.tokens = tokens;
        add(PUB, new Place("", 0, Origin.MACHINE), "pub's built-in package host");
    }

    List<Finding> findings() {
        return List.copyOf(findings.values());
    }

    List<Unplaced> unplaced() {
        return List.copyOf(unplaced);
    }

    /** Reads what the packages' pubspecs and lock files name. */
    void read(List<Packages.Member> members) {
        Map<Path, Packages.Member> byFolder = new HashMap<>();
        members.forEach(one -> byFolder.put(one.directory(), one));
        Map<Packages.Member, List<Packages.Member>> together = new LinkedHashMap<>();
        for (Packages.Member member : members) {
            read(member);
            together.computeIfAbsent(
                            Packages.resolvedAt(member, byFolder), root -> new ArrayList<>())
                    .add(member);
        }
        together.forEach(
                (root, all) -> {
                    if (!Files.isRegularFile(root.directory().resolve(LOCK))
                            && SqliteDownload.happens(root.content())) {
                        sqliteUnlocked(root, all);
                    }
                });
    }

    private void read(Packages.Member member) {
        for (Packages.Dependency one : member.dependencies()) {
            String dependency = one.name().getValue();
            Node hosted = addressOf(YamlText.get(one.source(), "hosted"));
            if (hosted != null) {
                hosted(dependency, hosted, places.of(one.file(), YamlText.line(hosted)));
            }
            Node git = addressOf(YamlText.get(one.source(), "git"));
            if (git != null) {
                git(dependency, git, places.of(one.file(), YamlText.line(git)));
            }
        }
        lock(member);
    }

    // Written alone or as the url among others.
    private static @Nullable Node addressOf(@Nullable Node source) {
        return source instanceof ScalarNode ? source : YamlText.get(source, "url");
    }

    private void lock(Packages.Member member) {
        Path file = member.directory().resolve(LOCK);
        if (BoundedFile.unreadable(file, BoundedFile.LOCK)) {
            unplaced.add(
                    Unplaced.failure("not read: too large or not readable", places.of(file, 1)));
        }
        Optional<String> text = BoundedFile.text(file, BoundedFile.LOCK);
        if (text.isEmpty()) {
            return;
        }
        try {
            Node packages = YamlText.get(YamlText.parse(text.get()).root(), "packages");
            YamlText.entries(packages)
                    .forEach(
                            (name, locked) -> {
                                locked(file, name, locked);
                                if (SqliteDownload.PACKAGE.equals(name.getValue())) {
                                    sqlite(file, locked, member);
                                }
                            });
        } catch (IOException e) {
            unplaced.add(Unplaced.failure("not read: " + e.getMessage(), places.of(file, 1)));
        }
    }

    private void locked(Path file, ScalarNode name, Node locked) {
        Node url = YamlText.get(locked, "description", "url");
        if (url == null) {
            return;
        }
        Place at = places.of(file, YamlText.line(url));
        if ("git".equals(YamlText.scalar(YamlText.get(locked, "source")))) {
            git(name.getValue(), url, at);
        } else {
            hosted(name.getValue(), url, at);
        }
    }

    private void sqlite(Path file, Node locked, Packages.Member member) {
        Node version = YamlText.get(locked, "version");
        if (version != null
                && SqliteDownload.hasHook(YamlText.scalar(version))
                && SqliteDownload.happens(member.content())) {
            sqliteHosts(places.of(file, YamlText.line(version)), member);
        }
    }

    // Without a lock file: pub takes the newest version a range allows, and an override anywhere in
    // a workspace in the place of every range.
    private void sqliteUnlocked(Packages.Member root, List<Packages.Member> together) {
        Map<String, Packages.Dependency> overridden = new HashMap<>();
        together.forEach(
                one -> one.overridden().forEach(o -> overridden.put(o.name().getValue(), o)));
        for (Packages.Member member : together) {
            for (Packages.Dependency asked : member.dependencies()) {
                String name = asked.name().getValue();
                if (!SqliteDownload.FIRST.containsKey(name)) {
                    continue;
                }
                // What it says of sqlite3 itself holds, whichever package brings it.
                String decides =
                        overridden.containsKey(SqliteDownload.PACKAGE)
                                ? SqliteDownload.PACKAGE
                                : name;
                sqliteAsked(decides, overridden.getOrDefault(decides, asked), root);
            }
        }
    }

    private void sqliteAsked(String name, Packages.Dependency one, Packages.Member root) {
        // One in a folder is read where it lies.
        if (YamlText.get(one.source(), "path") != null) {
            return;
        }
        Place at = places.of(one.file(), YamlText.line(one.name()));
        Optional<SdkRange> range = range(one.source());
        if (range.isEmpty()) {
            unplaced.add(
                    Unplaced.remark(
                            "the version asked of the package "
                                    + name
                                    + " cannot be read, so whether it brings a sqlite3 that"
                                    + " downloads its library when the app is built is not known",
                            at));
        } else if (range.get().reaches(Objects.requireNonNull(SqliteDownload.FIRST.get(name)))) {
            sqliteHosts(at, root);
        }
    }

    // A package without a version is asked in any; one from git has the version its commit says.
    private static Optional<SdkRange> range(Node source) {
        Node version = source instanceof ScalarNode ? source : YamlText.get(source, "version");
        String text = YamlText.scalar(version);
        if (text == null || text.isBlank()) {
            return YamlText.get(source, "git") == null
                    ? Optional.of(SdkRange.ANY)
                    : Optional.empty();
        }
        return SdkRange.parse(text);
    }

    private void sqliteHosts(Place asked, Packages.Member settings) {
        String note = "the package sqlite3 downloads its library from it when the app is built";
        Node server = SqliteDownload.server(settings.content());
        if (server == null) {
            RELEASES.forEach(host -> add(host, asked, note));
            return;
        }
        Place at = places.of(settings.pubspec(), YamlText.line(server));
        String host =
                Optional.ofNullable(YamlText.scalar(server))
                        .flatMap(HostUrl::parse)
                        .map(HostUrl::host)
                        .orElse(null);
        if (host == null) {
            notUnderstood(SqliteDownload.PACKAGE, at);
        } else if (RELEASES.contains(host)) {
            RELEASES.forEach(one -> add(one, at, note));
        } else {
            add(host, at, note);
        }
    }

    private void hosted(String dependency, Node address, Place at) {
        String url = YamlText.scalar(address);
        // Without a scheme it is the package's name at the built-in host.
        if (url == null || !url.contains("://")) {
            return;
        }
        Optional<String> host = HostUrl.parse(url).map(HostUrl::host);
        if (host.filter(PUB_BEFORE::equals).isPresent()) {
            return;
        }
        if (host.isEmpty()) {
            notUnderstood(dependency, at);
        } else if (add(host.get(), at, "the host of the package " + dependency)) {
            token(host.get(), at);
        }
    }

    private void git(String dependency, Node address, Place at) {
        String url = YamlText.scalar(address);
        if (url == null || HostUrl.isLocalFile(url)) {
            return;
        }
        String note = "the git repository of the package " + dependency;
        Matcher scp = SCP.matcher(url.strip());
        if (scp.matches()) {
            add(scp.group(1).toLowerCase(Locale.ROOT), at, note);
        } else if (url.contains("://")) {
            HostUrl.parse(url)
                    .ifPresentOrElse(
                            read -> add(read.host(), at, note),
                            () -> notUnderstood(dependency, at));
        }
    }

    /** Whether the host has a name the answer can hold. */
    private boolean add(String host, Place at, String note) {
        if (!NAME.matcher(host).matches()) {
            unplaced.add(
                    Unplaced.failure("a host with no full name cannot be opened: " + note, at));
            return false;
        }
        String key = "host." + host;
        findings.putIfAbsent(key, Answers.rule(key, host, at, note));
        return true;
    }

    private void token(String host, Place at) {
        Place stored = tokens.of(host).orElse(null);
        String key = "credential." + host;
        if (stored == null || findings.containsKey(key)) {
            return;
        }
        findings.put(
                key,
                Answers.rule(
                        key, host, stored, "pub's token for this host; its value is not shown"));
        unplaced.add(
                Unplaced.failure(
                        host
                                + " needs a token, which a task cannot give yet: pub takes the"
                                + " host's address from here, so its packages cannot be fetched"
                                + " through Porelo's broker",
                        at));
    }

    private void notUnderstood(String dependency, Place at) {
        unplaced.add(
                Unplaced.remark("the address of the package " + dependency + " names no host", at));
    }
}
