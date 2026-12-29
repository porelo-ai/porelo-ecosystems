package org.fuin.porelo.ecosystem.maven;

import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.Model;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginManagement;
import org.apache.maven.model.Repository;
import org.apache.maven.model.RepositoryPolicy;
import org.apache.maven.model.interpolation.ModelInterpolator;
import org.fuin.porelo.ecosystem.shared.HostUrl;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.UnknownValue;
import org.fuin.porelo.ecosystem.shared.Unplaced;
import org.jspecify.annotations.Nullable;

/**
 * Turns a repository, a mirror, a proxy or what a plugin reaches into the hosts a build must reach,
 * naming what cannot be filled in into the answer's own ordered sets.
 */
final class HostCollector {
    private static final String ENV_PREFIX = "env.";
    private static final Pattern EXPRESSION = Pattern.compile("\\$\\{([^}]+)}");

    private final Places places;
    private final UserSettings settings;
    private final Mirrors mirrors;
    private final MavenOptions options;
    private final Set<RepositoryHost> hosts;
    private final Set<UnknownValue> unknowns;
    private final Set<Unplaced> unplaced;

    /**
     * @param hosts where the hosts found go, in order
     * @param unknowns where what cannot be filled in goes, in order
     * @param unplaced where what needs no host goes, in order
     */
    HostCollector(
            Places places,
            UserSettings settings,
            MavenOptions options,
            Set<RepositoryHost> hosts,
            Set<UnknownValue> unknowns,
            Set<Unplaced> unplaced) {
        this.places = places;
        this.settings = settings;
        this.mirrors = new Mirrors(settings.mirrors());
        this.options = options;
        this.hosts = hosts;
        this.unknowns = unknowns;
        this.unplaced = unplaced;
    }

    void answerRepository(Repository repository, RepositoryHost.Kind kind, Model model) {
        // Maven asks such a repository for nothing.
        if (isOff(repository.getReleases()) && isOff(repository.getSnapshots())) {
            return;
        }
        InputLocation at = repository.getLocation("url");
        Place written = places.of(at != null ? at : repository.getLocation(""));
        // Only the super POM has no file, and its Central takes its URL from this property.
        Place place = written.file().isEmpty() ? movedCentral(model).orElse(written) : written;
        String url = repository.getUrl() == null ? "" : repository.getUrl();
        String id = repository.getId();
        if (id == null) {
            unknowns.add(
                    new UnknownValue(
                            "a repository",
                            "its id could not be filled in, so no mirror can be selected for it",
                            place));
            return;
        }
        // Maven selects a mirror before it looks at the URL it replaces.
        Optional<UserSettings.Mirror> mirror = mirrors.of(id, url, repository.getLayout());
        if (mirror.isPresent()) {
            answerMirror(mirror.get());
            answerWhatTheMirrorAsks(mirror.get(), id, url, place);
            return;
        }
        if (holdsExpression(url, place, id)) {
            return;
        }
        hostUrl(url, id, place)
                .ifPresent(
                        host ->
                                hosts.add(
                                        new RepositoryHost(
                                                id,
                                                host.host(),
                                                host.url(),
                                                kind,
                                                place,
                                                server(id, place))));
    }

    // Maven's order: what Maven is given, then the model with the settings' profiles, then the JVM.
    private Optional<Place> movedCentral(Model model) {
        String name = ModelInterpolator.MAVEN_REPO_CENTRAL_KEY;
        Optional<Place> given = options.userPlace(name);
        if (given.isPresent()) {
            return given;
        }
        if (model.getProperties().containsKey(name)) {
            InputLocation properties = model.getLocation("properties");
            InputLocation property = properties == null ? null : properties.getLocation(name);
            return property == null ? Optional.empty() : Optional.of(places.of(property));
        }
        return options.systemPlace(name);
    }

    private static boolean isOff(@Nullable RepositoryPolicy policy) {
        return policy != null && "false".equalsIgnoreCase(policy.getEnabled());
    }

    // A pattern other than everything can turn the build away, by what could not be filled in.
    private void answerWhatTheMirrorAsks(
            UserSettings.Mirror mirror, String id, String url, Place place) {
        if (mirror.mirrorOf().equals("*")) {
            return;
        }
        String asked = id + (mirror.mirrorOf().contains("external:") ? url : "");
        Matcher matcher = EXPRESSION.matcher(asked);
        while (matcher.find()) {
            unknowns.add(
                    new UnknownValue(
                            "${" + matcher.group(1) + "}",
                            "whether a repository goes to mirror "
                                    + mirror.id()
                                    + " depends on this, which nothing read here fills in",
                            place));
        }
    }

    private void answerMirror(UserSettings.Mirror mirror) {
        Place place = mirror.place();
        String id = mirror.id();
        if (mirror.blocked()) {
            unknowns.add(
                    new UnknownValue(
                            "mirror " + id,
                            "the settings mark it as blocked, so Maven blocks a build that would"
                                    + " go through it, and no host is reached",
                            place));
            return;
        }
        if (holdsExpression(mirror.url(), place, id)) {
            return;
        }
        hostUrl(mirror.url(), id, place)
                .ifPresent(
                        host ->
                                hosts.add(
                                        new RepositoryHost(
                                                id,
                                                host.host(),
                                                host.url(),
                                                RepositoryHost.Kind.MIRROR,
                                                place,
                                                server(id, place),
                                                mirror.mirrorOf(),
                                                mirror.layouts(),
                                                settings.mirrors().indexOf(mirror))));
    }

    void answerProxy(UserSettings.Proxy proxy) {
        String url = proxy.protocol() + "://" + proxy.host() + ":" + proxy.port();
        if (holdsExpression(url, proxy.place(), proxy.id())) {
            return;
        }
        hostUrl(url, proxy.id(), proxy.place())
                .ifPresent(
                        host ->
                                hosts.add(
                                        new RepositoryHost(
                                                proxy.id(),
                                                host.host(),
                                                host.url(),
                                                RepositoryHost.Kind.PROXY,
                                                proxy.place(),
                                                new ServerReference(
                                                        proxy.id(),
                                                        proxy.authenticated(),
                                                        proxy.place()))));
    }

    void answerWhatItReaches(Plugin plugin, @Nullable PluginManagement managed) {
        for (PluginHosts.Reached reached : PluginHosts.of(plugin, managed)) {
            Place place = places.of(reached.location());
            String id = plugin.getArtifactId();
            if (!holdsExpression(reached.url(), place, id)) {
                hostUrl(reached.url(), id, place)
                        .ifPresent(
                                host ->
                                        hosts.add(
                                                new RepositoryHost(
                                                        id,
                                                        host.host(),
                                                        host.url(),
                                                        RepositoryHost.Kind.PLUGIN_REACHES,
                                                        place,
                                                        new ServerReference(id, false, place))));
            }
        }
    }

    private boolean holdsExpression(String url, Place place, String id) {
        Matcher matcher = EXPRESSION.matcher(url);
        boolean found = false;
        while (matcher.find()) {
            found = true;
            String name = matcher.group(1);
            unknowns.add(
                    new UnknownValue(
                            "${" + name + "}",
                            name.startsWith(ENV_PREFIX)
                                    ? "the URL of repository "
                                            + id
                                            + " needs an environment variable, and none is read"
                                    : "the URL of repository "
                                            + id
                                            + " needs this property, and nothing read defines it",
                            place));
        }
        return found;
    }

    private Optional<HostUrl> hostUrl(String url, String id, Place place) {
        Optional<HostUrl> parsed = HostUrl.parse(url);
        if (parsed.isPresent()) {
            return parsed;
        }
        if (HostUrl.isLocalFile(url)) {
            unplaced.add(
                    Unplaced.remark(
                            "repository "
                                    + id
                                    + " is a local file URL and needs no host; its path must exist in the task",
                            place));
        } else {
            unknowns.add(
                    new UnknownValue(
                            "repository " + id, "its URL names no host that can be read", place));
        }
        return Optional.empty();
    }

    private ServerReference server(String id, Place repositoryPlace) {
        UserSettings.Server server = settings.servers().get(id);
        return server == null
                ? new ServerReference(id, false, repositoryPlace)
                : new ServerReference(id, true, server.place());
    }
}
