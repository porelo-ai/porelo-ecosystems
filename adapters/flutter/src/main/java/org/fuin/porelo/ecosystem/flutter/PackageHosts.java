package org.fuin.porelo.ecosystem.flutter;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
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
    private final List<Unplaced> unplaced = new ArrayList<>();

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

    /** Reads what a package's pubspec and its lock file name. */
    void read(Packages.Member member) {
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
        Path file = member.directory().resolve("pubspec.lock");
        if (BoundedFile.unreadable(file, BoundedFile.LOCK)) {
            unplaced.add(new Unplaced("not read: too large or not readable", places.of(file, 1)));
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
            unplaced.add(new Unplaced("not read: " + e.getMessage(), places.of(file, 1)));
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
        if (version == null
                || !SqliteDownload.happens(YamlText.scalar(version), member.content())) {
            return;
        }
        String note = "the package sqlite3 downloads its library from it when the app is built";
        Node server = SqliteDownload.server(member.content());
        if (server == null) {
            Place at = places.of(file, YamlText.line(version));
            RELEASES.forEach(host -> add(host, at, note));
            return;
        }
        Place at = places.of(member.pubspec(), YamlText.line(server));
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
            unplaced.add(new Unplaced("a host with no full name cannot be opened: " + note, at));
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
                new Unplaced(
                        host
                                + " needs a token, which a task cannot give yet: pub takes the"
                                + " host's address from here, so its packages cannot be fetched"
                                + " through Porelo's broker",
                        at));
    }

    private void notUnderstood(String dependency, Place at) {
        unplaced.add(
                new Unplaced("the address of the package " + dependency + " names no host", at));
    }
}
