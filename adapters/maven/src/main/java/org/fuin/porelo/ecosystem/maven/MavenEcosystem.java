package org.fuin.porelo.ecosystem.maven;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Ecosystem;
import org.fuin.porelo.ecosystem.api.EcosystemContracts;
import org.fuin.porelo.ecosystem.api.EcosystemMain;
import org.fuin.porelo.ecosystem.api.EcosystemRefused;
import org.fuin.porelo.ecosystem.api.Extension;
import org.fuin.porelo.ecosystem.api.File;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.NotOffered;
import org.fuin.porelo.ecosystem.api.Offer;
import org.fuin.porelo.ecosystem.api.OfferGone;
import org.fuin.porelo.ecosystem.api.Offers;
import org.fuin.porelo.ecosystem.api.ProjectKind;
import org.fuin.porelo.ecosystem.api.Repository;
import org.fuin.porelo.ecosystem.api.Resolution;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.RepositoryRedirects;
import org.fuin.porelo.ecosystem.shared.UnknownValue;
import org.fuin.porelo.ecosystem.shared.Unplaced;
import org.fuin.porelo.ecosystem.shared.Vendors;
import org.fuin.porelo.forge.http.HttpObserver;
import org.fuin.porelo.telemetry.Telemetry;
import org.fuin.porelo.wire.LimitFactors;
import org.fuin.porelo.wire.adapter.AdapterDescription;
import org.fuin.porelo.wire.adapter.AdapterTelemetry;

/**
 * The Maven adapter behind Porelo's contract. Each host and credential has a key of its own, since
 * Porelo reads two values under one key as a disagreement.
 */
public final class MavenEcosystem implements Ecosystem {
    /** The name of its adapter directory, which its {@code describe} answers. */
    public static final String NAME = "maven";

    // A vendor reads it as who asks.
    private static final String PACKAGE = "porelo-ecosystem-" + NAME;

    private static final AdapterDescription DESCRIPTION =
            AdapterDescription.of(
                    NAME,
                    List.of(),
                    AdapterDescription.Service.of(
                            EcosystemContracts.BUILD_TOOL,
                            List.of("basic", "header"),
                            "detect",
                            "configure",
                            "resolve",
                            "offered-credentials",
                            "offered-secret"));

    private final Vendors vendors;

    /**
     * The adapter as it is installed: its environment holds what Porelo passed for the call, and
     * its time limits stand at their defaults until Porelo hands on the factors.
     */
    public MavenEcosystem() {
        this(HttpObserver.NONE);
    }

    /** The same adapter, whose observer is told of each request to a vendor. */
    MavenEcosystem(HttpObserver observer) {
        this(new Vendors(PACKAGE, observer));
    }

    MavenEcosystem(Vendors vendors) {
        this.vendors = vendors;
    }

    /**
     * Runs the adapter as an executable.
     *
     * @param arguments {@code describe}, or {@code serve <socket>}, either after {@code --limits
     *     <line>} when Porelo hands on its factors
     */
    public static void main(String[] arguments) {
        // A library brings SLF4J without a logger, which is no fault; its errors still show.
        System.setProperty("slf4j.internal.verbosity", "ERROR");
        EcosystemMain.run(telemetry(), opened -> new MavenEcosystem(opened.observer()), arguments);
    }

    private static AdapterTelemetry<Telemetry> telemetry() {
        return new AdapterTelemetry<>(
                Telemetry.off(),
                () -> Telemetry.service(PACKAGE, version(), System.getenv()),
                // Porelo is the caller, so its trace is the parent and not only a link.
                (opened, routes) -> opened.served(routes, true),
                Telemetry::close);
    }

    /** The version of the package the adapter comes in. */
    static String version() {
        try (InputStream version = MavenEcosystem.class.getResourceAsStream("version.txt")) {
            if (version == null) {
                throw new IllegalStateException("the adapter is built without its version");
            }
            return new String(version.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public String ecosystem() {
        return NAME;
    }

    /** Returns the adapter whose vendors' limits follow these factors' {@code services}. */
    @Override
    public Ecosystem withLimits(LimitFactors limits) {
        return new MavenEcosystem(vendors.withLimits(limits));
    }

    /**
     * Returns the build-tool service this adapter serves: every function, {@code resolve} among
     * them, and the credential kinds Porelo's broker lends for its repositories.
     */
    @Override
    public AdapterDescription describe() {
        return DESCRIPTION;
    }

    @Override
    public Detection detect(Path directory, Path home) {
        ToolNeeds needs = new ToolNeeds(directory.toAbsolutePath());
        ContainerUse containers = new ContainerUse();
        ToolchainUse toolchains = new ToolchainUse();
        ViewUse views = new ViewUse();
        RepositoryHostsAnswer answer;
        try {
            answer =
                    RepositoryHosts.read(
                            directory,
                            home,
                            (model, parentsLeftOff, places) -> {
                                needs.read(model, parentsLeftOff, places);
                                containers.read(model, places);
                                toolchains.read(model, places);
                                views.read(model, places);
                            });
        } catch (NotAMavenCheckoutException e) {
            throw new EcosystemRefused(EcosystemRefused.Reason.NOT_RECOGNIZED, "");
        } catch (IOException e) {
            throw new EcosystemRefused(
                    EcosystemRefused.Reason.UNREADABLE, String.valueOf(e.getMessage()));
        }
        containers.readBroughtIn();
        List<Finding> findings = new ArrayList<>(needs.findings(answer.firstUnread()));
        List<Tool> tools = needs.tools(findings);
        answer.hosts().forEach(host -> findings.addAll(ofHost(host)));
        findings.addAll(ToolRepository.of(answer.hosts()));
        findings.addAll(containers.findings());
        answer.unknowns().forEach(unknown -> findings.add(ofUnknown(unknown)));
        Path checkout = directory.toAbsolutePath();
        OwnSettings.Answer own = OwnSettings.of(checkout, MavenOptions.read(checkout));
        own.finding().ifPresent(findings::add);
        views.finding().ifPresent(findings::add);
        return new Detection(
                new ProjectKind("java", "Java"),
                findings.stream().distinct().toList(),
                tools,
                Stream.of(
                                answer.unplaced(),
                                needs.unplaced(),
                                containers.unplaced(),
                                toolchains.unplaced(),
                                own.notes())
                        .flatMap(List::stream)
                        .map(MavenEcosystem::ofUnplaced)
                        .distinct()
                        .toList());
    }

    @Override
    public Resolution resolve(Path directory, Path home, List<Finding> findings, List<Tool> tools) {
        return vendors.ask(fetch -> new ToolResolver(fetch).resolve(findings, tools));
    }

    @Override
    public Offers offeredCredentials(Path directory, Path home) {
        CredentialOffers.Answer answer;
        try {
            answer = CredentialOffers.of(directory, home);
        } catch (NotAMavenCheckoutException e) {
            throw new EcosystemRefused(EcosystemRefused.Reason.NOT_RECOGNIZED, "");
        } catch (IOException e) {
            throw new EcosystemRefused(
                    EcosystemRefused.Reason.UNREADABLE, String.valueOf(e.getMessage()));
        }
        return new Offers(
                answer.offers().stream().map(MavenEcosystem::ofOffer).toList(),
                answer.notOffered().stream().map(MavenEcosystem::ofNotOffered).toList());
    }

    @Override
    public String offeredSecret(Path directory, Path home, String id) {
        try {
            return CredentialOffers.secret(directory, home, id);
        } catch (CredentialOffers.OfferGone e) {
            throw new OfferGone(e.id());
        } catch (NotAMavenCheckoutException e) {
            throw new EcosystemRefused(EcosystemRefused.Reason.NOT_RECOGNIZED, "");
        } catch (IOException e) {
            throw new EcosystemRefused(
                    EcosystemRefused.Reason.UNREADABLE, String.valueOf(e.getMessage()));
        }
    }

    @Override
    public List<File> configure(List<Repository> repositories) {
        return MavenSettingsFile.of(repositories);
    }

    @Override
    public List<File> configure(List<Repository> repositories, Extension extension) {
        Map<String, String> mirrorOf = MavenExtension.mirrorOf(extension, repositories);
        // A checked-in file serves only a command that names it; a plain build reads this one.
        MavenExtension.checkOwnSettings(extension);
        return MavenSettingsFile.of(repositories, mirrorOf);
    }

    private static List<Finding> ofHost(RepositoryHost host) {
        ServerReference server = host.server();
        Finding asHost =
                Answers.rule(
                        "host." + host.host(),
                        host.host(),
                        host.place(),
                        noteOf(host)
                                + (server.known()
                                                || host.kind() == RepositoryHost.Kind.PLUGIN_REACHES
                                        ? ""
                                        : ", with no credential named"));
        List<Finding> findings = new ArrayList<>(List.of(asHost));
        if (host.kind() != RepositoryHost.Kind.PROXY) {
            RepositoryRedirects.of(host.host())
                    .forEach(target -> findings.add(ofRedirect(host, target)));
        }
        if (server.known()) {
            findings.add(
                    Answers.rule(
                            "credential." + server.id(),
                            server.id(),
                            server.place(),
                            "named by " + noteOf(host) + "; its value is not read"));
        }
        return findings;
    }

    private static Finding ofRedirect(RepositoryHost host, String target) {
        return Answers.rule(
                "host." + target,
                target,
                host.place(),
                host.host() + " redirects to it, for " + noteOf(host));
    }

    private static String noteOf(RepositoryHost host) {
        String what =
                switch (host.kind()) {
                    case REPOSITORY -> "repository ";
                    case PLUGIN_REPOSITORY -> "plugin repository ";
                    case MIRROR -> "mirror ";
                    case PLUGIN_REACHES -> "the plugin ";
                    case PROXY -> "proxy ";
                };
        // A checkout can move the super POM's Central by a property and still leave it no file.
        boolean builtIn =
                host.place().file().isEmpty()
                        && (host.kind() == RepositoryHost.Kind.REPOSITORY
                                || host.kind() == RepositoryHost.Kind.PLUGIN_REPOSITORY)
                        && withoutEndSlash(host.url())
                                .equals(withoutEndSlash(MavenDownloads.CENTRAL));
        return (builtIn ? "Maven's built-in " : "") + what + host.id() + " at " + host.url();
    }

    private static String withoutEndSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static Offer ofOffer(CredentialOffers.Offer offer) {
        Place place = offer.place();
        return new Offer(
                offer.id(),
                offer.address(),
                Offer.Named.valueOf(offer.addressFrom().name()),
                offer.kind() == CredentialOffers.Kind.BASIC ? Offer.Kind.BASIC : Offer.Kind.HEADER,
                offer.login(),
                offer.header(),
                place.file(),
                place.line(),
                settingsOrigin(place),
                offer.typed());
    }

    private static NotOffered ofNotOffered(CredentialOffers.NotOffered notOffered) {
        Place place = notOffered.place();
        return new NotOffered(
                notOffered.id(),
                notOffered.reason(),
                place.file(),
                place.line(),
                settingsOrigin(place));
    }

    // CredentialOffers reads no server of the checkout's own settings.
    private static Offer.Origin settingsOrigin(Place place) {
        if (place.origin() == Origin.CHECKOUT) {
            throw new IllegalStateException("a checkout's server was offered: " + place.file());
        }
        return Offer.Origin.valueOf(place.origin().name());
    }

    private static Finding ofUnknown(UnknownValue unknown) {
        return Answers.unknown(
                Finding.Part.RULES, "unknown." + unknown.what(), unknown.place(), unknown.why());
    }

    private static org.fuin.porelo.ecosystem.api.Unplaced ofUnplaced(Unplaced unplaced) {
        Place place = unplaced.place();
        return new org.fuin.porelo.ecosystem.api.Unplaced(
                place.file().isEmpty() ? "pom.xml" : place.file(),
                place.line(),
                unplaced.note(),
                unplaced.failure());
    }
}
