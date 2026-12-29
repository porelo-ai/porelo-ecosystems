package org.fuin.porelo.ecosystem.gradle;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.OwnFile;
import org.fuin.porelo.ecosystem.shared.Place;

/**
 * What the {@code repositories} blocks of scripts download from, and the names of the properties
 * their credentials are read from. Where a build publishes is no need of it.
 */
final class RepositoryBlocks {
    private static final String CENTRAL = "repo.maven.apache.org";
    private static final Map<String, String> NAMED_HOSTS =
            Map.of(
                    "mavenCentral", CENTRAL,
                    "google", "dl.google.com",
                    "gradlePluginPortal", "plugins.gradle.org",
                    "jcenter", "jcenter.bintray.com");
    private static final Pattern NAMED =
            Pattern.compile("\\b(mavenCentral|google|gradlePluginPortal|jcenter)\\s*+[({]");
    private static final Pattern ADDRESS =
            Pattern.compile(
                    "\\b(?:url(?:\\s*+(?:=|\\(|\\.set\\s*+\\()|\\s)|setUrl\\s*+\\("
                            + "|(?:maven|ivy)\\s*+\\((?!\\s*+\\)))"
                            + "\\s*+(?:url\\s*+=\\s*+)?(?:(?:(?:root)?[pP]roject\\.)?uri\\s*+\\("
                            + "|(?:new\\s++)?(?:java\\.net\\.)?URI(?:\\.create)?\\s*+\\()?\\s*+");
    private static final Pattern PLUGIN_REPOSITORY =
            Pattern.compile(
                    "\\b(?:maven|ivy|mavenCentral|google|gradlePluginPortal|jcenter|mavenLocal)\\s*+[({]");
    private static final Pattern CREDENTIALS = Pattern.compile("\\bcredentials\\s*+([({])");
    private static final Pattern BY_IDENTITY =
            Pattern.compile("^(?:PasswordCredentials|HttpHeaderCredentials)\\b");
    private static final Pattern REPOSITORY_NAME =
            Pattern.compile("\\bname\\s*+=?+\\s*+[\"']([\\w.-]{1,64})[\"']");
    private static final Pattern READ_FROM =
            Pattern.compile(
                    "\\b(?:findProperty|property|gradleProperty|environmentVariable|getenv)"
                            + "\\s*+\\(\\s*+[\"']([\\w.-]{1,100})[\"']");
    private static final Pattern BARE =
            Pattern.compile(
                    "\\b(?:username|password|value)\\s*+=?+\\s*+[\"']?\\$?\\{?(?:project\\.)?([A-Za-z_]\\w{0,99})");

    private final Map<String, String> identities = new IdentityHashMap<>();
    private final FilePlaces places;
    private final GradleProperties properties;
    private final Hosts hosts;
    private final Map<String, Finding> findings = new LinkedHashMap<>();
    private final List<Unplaced> unplaced = new ArrayList<>();

    /**
     * Reads into the hosts of a build.
     *
     * @param places how a place is written
     * @param properties what a name in an address stands for
     * @param hosts takes the hosts
     */
    RepositoryBlocks(FilePlaces places, GradleProperties properties, Hosts hosts) {
        this.places = places;
        this.properties = properties;
        this.hosts = hosts;
    }

    /** The repositories a task declares, and the credentials' names. */
    List<Finding> findings() {
        return List.copyOf(findings.values());
    }

    /** The repositories whose address is not known. */
    List<Unplaced> unplaced() {
        return List.copyOf(unplaced);
    }

    /** Reads one script. */
    void read(Script script) {
        Surroundings surroundings = new Surroundings(script);
        for (Matcher one : script.find(NAMED)) {
            Surroundings.Around around = surroundings.at(one.start());
            if (around.downloads()) {
                String name = one.group(1);
                hosts.add(
                        NAMED_HOSTS.getOrDefault(name, CENTRAL),
                        at(script, one.start()),
                        name + "()" + around.condition());
            }
        }
        for (Matcher one : script.find(ADDRESS)) {
            Surroundings.Around around = surroundings.at(one.start());
            if (around.downloads()) {
                take(
                        Address.read(script, one.end(), properties),
                        at(script, one.start()),
                        around.condition());
            }
        }
        int read = 0;
        for (Matcher one : script.find(CREDENTIALS)) {
            if (one.start() >= read && surroundings.at(one.start()).downloads()) {
                read = nameCredential(script, one);
            }
        }
    }

    /** Whether a build's settings name where its plugins come from. */
    static boolean namesPluginRepositories(Script settings) {
        Surroundings surroundings = new Surroundings(settings);
        return settings.find(PLUGIN_REPOSITORY).stream()
                .map(one -> surroundings.at(one.start()))
                .anyMatch(around -> around.downloads() && around.plugins());
    }

    private void take(Address.Read read, Place at, String condition) {
        switch (read) {
            case Address.Read.NoHost folder -> {}
            case Address.Read.Unknown unknown ->
                    unplaced.add(
                            new Unplaced(
                                    at.file(),
                                    at.line(),
                                    "a repository whose address the build's code makes, so its host"
                                            + " is unknown"
                                            + OwnFile.HOST_OR_TOOL,
                                    false));
            case Address.Read.Known known -> declare(known.address(), at, condition);
        }
    }

    private void declare(Address address, Place script, String condition) {
        GradleProperties.Property property = address.property();
        Place at = property == null ? script : property.place();
        String url = address.url();
        String what =
                "a repository"
                        + (url == null
                                ? " whose address is made by the build's code from its path on, so"
                                        + " no credential can be recorded for it here"
                                : " at " + url)
                        + condition;
        if (property != null && property.yours()) {
            what +=
                    "; a task does not have this file of yours, so the project must name the address";
        }
        hosts.add(address.host(), at, what);
        // Porelo declares a repository for a task only by https.
        if (url != null && url.startsWith("https://")) {
            String key = "repository." + RepositoryName.of(url);
            findings.putIfAbsent(
                    key,
                    Answers.rule(
                            key,
                            url,
                            at,
                            "a repository a task's Gradle reaches"
                                    + condition
                                    + "; where you record a credential"
                                    + " for its address, through Porelo's broker"));
        }
    }

    // Answers where the credentials end, since what stands in them is read with them.
    private int nameCredential(Script script, Matcher credentials) {
        int open = credentials.start(1);
        String inside = script.inside(open);
        int end = script.close(open);
        int block = end < 0 ? end : script.next(end + 1);
        if (credentials.group(1).equals("(") && script.close(block) > 0) {
            inside += "\n" + script.inside(block);
            end = script.close(block);
        }
        Set<String> names = new LinkedHashSet<>();
        if (end == script.close(open)
                && credentials.group(1).equals("(")
                && BY_IDENTITY.matcher(inside).find()) {
            nameByIdentity(script, credentials.start(), inside.startsWith("Http"), names);
        }
        Matcher readFrom = READ_FROM.matcher(inside);
        while (readFrom.find()) {
            names.add(readFrom.group(1));
        }
        Matcher bare = BARE.matcher(inside);
        while (bare.find()) {
            // Only a name a properties file sets: any other could be a literal secret.
            Optional.of(bare.group(1))
                    .filter(name -> properties.placeOf(name).isPresent())
                    .ifPresent(names::add);
        }
        for (String name : names) {
            String key = "credential." + name;
            Place at = properties.placeOf(name).orElseGet(() -> at(script, credentials.start()));
            findings.putIfAbsent(
                    key,
                    Answers.rule(
                            key,
                            name,
                            at,
                            "the name a repository's credential is read from; its value is not"
                                    + " read, record it with Porelo for the repository's address"));
        }
        return Math.max(end, credentials.end());
    }

    // Gradle then reads the properties named after the repository.
    private void nameByIdentity(Script script, int offset, boolean header, Set<String> names) {
        String identity =
                identities.computeIfAbsent(
                        script.own(offset, 0),
                        own -> {
                            Matcher name = REPOSITORY_NAME.matcher(own);
                            return name.find() ? name.group(1) : "maven";
                        });
        names.add(identity + (header ? "AuthHeaderName" : "Username"));
        names.add(identity + (header ? "AuthHeaderValue" : "Password"));
        Place at = at(script, offset);
        unplaced.add(
                new Unplaced(
                        at.file(),
                        at.line(),
                        "Gradle checks these credentials by name before a task's settings can fill"
                                + " them, so a build in a task stops until "
                                + String.join(" and ", names)
                                + " are set there, to any value: Porelo's broker adds the real"
                                + " one",
                        true));
    }

    private Place at(Script script, int offset) {
        return places.of(script.file(), script.line(offset));
    }
}
