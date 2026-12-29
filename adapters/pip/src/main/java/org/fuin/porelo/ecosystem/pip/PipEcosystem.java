package org.fuin.porelo.ecosystem.pip;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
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
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.Vendors;
import org.fuin.porelo.forge.http.HttpObserver;
import org.fuin.porelo.telemetry.Telemetry;
import org.fuin.porelo.wire.LimitFactors;
import org.fuin.porelo.wire.adapter.AdapterDescription;
import org.fuin.porelo.wire.adapter.AdapterTelemetry;

/** The pip adapter behind Porelo's contract. */
public final class PipEcosystem implements Ecosystem {
    /** The name of its adapter directory, which its {@code describe} answers. */
    public static final String NAME = "pip";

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
    public PipEcosystem() {
        this(HttpObserver.NONE);
    }

    /** The same adapter, whose observer is told of each request to a vendor. */
    PipEcosystem(HttpObserver observer) {
        this(new Vendors(PACKAGE, observer));
    }

    PipEcosystem(Vendors vendors) {
        this.vendors = vendors;
    }

    /**
     * Runs the adapter as an executable.
     *
     * @param arguments {@code describe}, or {@code serve <socket>}, either after {@code --limits
     *     <line>} when Porelo hands on its factors
     */
    public static void main(String[] arguments) {
        EcosystemMain.run(telemetry(), opened -> new PipEcosystem(opened.observer()), arguments);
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
        try (InputStream version = PipEcosystem.class.getResourceAsStream("version.txt")) {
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
        return new PipEcosystem(vendors.withLimits(limits));
    }

    /**
     * Returns the build-tool service this adapter serves, and the credential kinds Porelo's broker
     * lends for its indexes. It offers no credential: the person records one with Porelo.
     */
    @Override
    public AdapterDescription describe() {
        return DESCRIPTION;
    }

    @Override
    public Detection detect(Path directory, Path home) {
        return detect(directory, home, PipSettings.MACHINE);
    }

    static Detection detect(Path directory, Path home, List<Path> machineSettings) {
        if (!recognized(directory)) {
            throw new EcosystemRefused(EcosystemRefused.Reason.NOT_RECOGNIZED, "");
        }
        List<Path> own = PipSettings.ofPerson(home);
        Reading reading = new Reading(new FilePlaces(directory, home, own.toArray(Path[]::new)));
        ProjectFile project = ProjectFile.of(reading, "pyproject.toml");
        ProjectFile uvToml = ProjectFile.of(reading, "uv.toml");
        IniFile setup =
                IniFile.parse(
                        reading.text(reading.checkout().resolve("setup.cfg"), BoundedFile.BY_HAND)
                                .orElse(""));
        ProjectTools tools = new ProjectTools(reading, project, uvToml, setup);
        boolean uv = tools.uv();
        boolean ubuntusPython = new PythonNeed(reading, project, setup).collect(uv);
        tools.others(uv, ubuntusPython);
        PipSettings settings =
                new PipSettings(
                        reading, Stream.concat(own.stream(), machineSettings.stream()).toList());
        new IndexHosts(reading, project, uvToml, setup).collect(settings, uv);
        new ViewSigns(reading, new ProjectParts(reading, project, setup))
                .proposal()
                .ifPresent(reading::add);
        return reading.answer();
    }

    private static boolean recognized(Path directory) {
        if (Stream.of("pyproject.toml", "setup.cfg", "setup.py")
                .anyMatch(name -> Files.isRegularFile(directory.resolve(name)))) {
            return true;
        }
        if (!Files.isDirectory(directory)) {
            return false;
        }
        try (DirectoryStream<Path> files =
                Files.newDirectoryStream(directory, "requirements*.txt")) {
            for (Path file : files) {
                if (Files.isRegularFile(file)) {
                    return true;
                }
            }
            return false;
        } catch (IOException | DirectoryIteratorException e) {
            throw new EcosystemRefused(
                    EcosystemRefused.Reason.UNREADABLE, "the checkout could not be listed");
        }
    }

    @Override
    public Resolution resolve(Path directory, Path home, List<Finding> findings, List<Tool> tools) {
        return vendors.ask(fetch -> new ToolResolver(fetch).resolve(findings, tools));
    }

    @Override
    public List<File> configure(List<Repository> repositories) {
        return PipConf.of(repositories);
    }
}
