package org.fuin.porelo.ecosystem.flutter;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Ecosystem;
import org.fuin.porelo.ecosystem.api.EcosystemContracts;
import org.fuin.porelo.ecosystem.api.EcosystemMain;
import org.fuin.porelo.ecosystem.api.EcosystemRefused;
import org.fuin.porelo.ecosystem.api.File;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Repository;
import org.fuin.porelo.ecosystem.api.Resolution;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.Vendors;
import org.fuin.porelo.forge.http.HttpObserver;
import org.fuin.porelo.telemetry.Telemetry;
import org.fuin.porelo.wire.LimitFactors;
import org.fuin.porelo.wire.adapter.AdapterDescription;
import org.fuin.porelo.wire.adapter.AdapterTelemetry;

/** The Flutter adapter behind Porelo's contract. */
public final class FlutterEcosystem implements Ecosystem {
    /** The name of its adapter directory, which its {@code describe} answers. */
    public static final String NAME = "flutter";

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
                            "resolve"));

    private final Vendors vendors;

    /**
     * The adapter as it is installed: its environment holds what Porelo passed for the call, and
     * its time limits stand at their defaults until Porelo hands on the factors.
     */
    public FlutterEcosystem() {
        this(HttpObserver.NONE);
    }

    /** The same adapter, whose observer is told of each request to a vendor. */
    FlutterEcosystem(HttpObserver observer) {
        this(new Vendors(PACKAGE, observer));
    }

    private FlutterEcosystem(Vendors vendors) {
        this.vendors = vendors;
    }

    /**
     * Runs the adapter as an executable.
     *
     * @param arguments {@code describe}, or {@code serve <socket>}, either after {@code --limits
     *     <line>} when Porelo hands on its factors
     */
    public static void main(String[] arguments) {
        EcosystemMain.run(
                telemetry(), opened -> new FlutterEcosystem(opened.observer()), arguments);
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
        try (InputStream version = FlutterEcosystem.class.getResourceAsStream("version.txt")) {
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
        return new FlutterEcosystem(vendors.withLimits(limits));
    }

    /** Returns the build-tool service, without the functions that offer credentials. */
    @Override
    public AdapterDescription describe() {
        return DESCRIPTION;
    }

    @Override
    public Detection detect(Path directory, Path home) {
        Path checkout = FilePlaces.realOrNormal(directory);
        Packages.Answer packages;
        try {
            packages = Packages.of(checkout);
        } catch (IOException e) {
            throw new EcosystemRefused(
                    EcosystemRefused.Reason.UNREADABLE, "the checkout could not be listed");
        }
        if (packages.members().isEmpty()) {
            if (packages.unread().isEmpty()) {
                throw new EcosystemRefused(EcosystemRefused.Reason.NOT_RECOGNIZED, "");
            }
            Packages.Unread first = packages.unread().getFirst();
            throw new EcosystemRefused(
                    EcosystemRefused.Reason.UNREADABLE,
                    checkout.relativize(first.file()) + ": " + first.why());
        }
        FlutterNeeds needs = FlutterNeeds.of(checkout, home, packages);
        return new Detection(
                needs.kind(),
                needs.findings(),
                needs.tools(),
                needs.unplaced().stream()
                        .map(
                                one ->
                                        new Unplaced(
                                                one.place().file(),
                                                one.place().line(),
                                                one.note(),
                                                one.failure()))
                        .distinct()
                        .toList());
    }

    @Override
    public Resolution resolve(Path directory, Path home, List<Finding> findings, List<Tool> tools) {
        return vendors.ask(fetch -> new SdkResolver(fetch).resolve(findings, tools));
    }

    /**
     * Returns no file: pub takes a package host's address from the pubspec alone, so none could
     * send it through the broker.
     */
    @Override
    public List<File> configure(List<Repository> repositories) {
        return List.of();
    }
}
