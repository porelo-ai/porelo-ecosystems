package org.fuin.porelo.ecosystem.npm;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Ecosystem;
import org.fuin.porelo.ecosystem.api.EcosystemContracts;
import org.fuin.porelo.ecosystem.api.EcosystemMain;
import org.fuin.porelo.ecosystem.api.Extension;
import org.fuin.porelo.ecosystem.api.File;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.ProjectKind;
import org.fuin.porelo.ecosystem.api.Repository;
import org.fuin.porelo.ecosystem.api.Resolution;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Asked;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Tools;
import org.fuin.porelo.ecosystem.shared.Vendors;
import org.fuin.porelo.forge.http.HttpObserver;
import org.fuin.porelo.telemetry.Telemetry;
import org.fuin.porelo.wire.LimitFactors;
import org.fuin.porelo.wire.adapter.AdapterDescription;
import org.fuin.porelo.wire.adapter.AdapterTelemetry;

/** The npm adapter behind Porelo's contract, for npm, pnpm, Yarn and nub. */
public final class NpmEcosystem implements Ecosystem {
    /** The name of its adapter directory, which its {@code describe} answers. */
    public static final String NAME = "npm";

    /** The key of Node among the tools. */
    static final String NODE = "node";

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
    public NpmEcosystem() {
        this(HttpObserver.NONE);
    }

    /** The same adapter, whose observer is told of each request to a vendor. */
    NpmEcosystem(HttpObserver observer) {
        this(new Vendors(PACKAGE, observer));
    }

    NpmEcosystem(Vendors vendors) {
        this.vendors = vendors;
    }

    /**
     * Runs the adapter as an executable.
     *
     * @param arguments {@code describe}, or {@code serve <socket>}, either after {@code --limits
     *     <line>} when Porelo hands on its factors
     */
    public static void main(String[] arguments) {
        EcosystemMain.run(telemetry(), opened -> new NpmEcosystem(opened.observer()), arguments);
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
        try (InputStream version = NpmEcosystem.class.getResourceAsStream("version.txt")) {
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
        return new NpmEcosystem(vendors.withLimits(limits));
    }

    /**
     * Returns the build-tool service this adapter serves. It offers no credential: the person
     * records one with Porelo, whose broker adds it.
     */
    @Override
    public AdapterDescription describe() {
        return DESCRIPTION;
    }

    @Override
    public Detection detect(Path directory, Path home) {
        Checkout checkout = Checkout.open(directory, home);
        List<Finding> findings = new ArrayList<>();
        Reached reached = new Reached();
        Asked wished = NodeNeed.of(checkout, one -> reached.failure(one.place(), one.note()));
        Finding node = wished.finding();
        findings.add(node);
        // Node's own binary is linked against it from 26 on, and the base image lacks it: without
        // it no node starts at all.
        Finding library =
                Answers.line(
                        node, "package.libatomic1", "libatomic1", "a library Node's binary needs");
        findings.add(library);
        ManagerNeed.Manager managed = ManagerNeed.of(checkout);
        Finding manager = managed.finding();
        findings.add(manager);
        Registries.Settings settings = Registries.read(checkout, manager, reached);
        if (ManagerNeed.isModernYarn(manager)) {
            boolean scripts =
                    YarnSettings.read(checkout, reached)
                            .orElseGet(() -> !ManagerNeed.isYarnWithoutScripts(manager));
            settings = new Registries.Settings(!scripts, settings.ownDefault());
        }
        Optional<Place> addon = Lockfiles.read(checkout, manager, settings, reached);
        addon.or(() -> ownAddon(checkout)).ifPresent(at -> findings.addAll(compiler(at)));
        findings.addAll(reached.findings());
        ViewSigns.of(checkout).ifPresent(findings::add);
        Tool nodeTool =
                Tools.tool(
                        NODE,
                        "Node",
                        "",
                        node.unknown() ? node.note() : Tools.NOT_LOOKED_UP,
                        wished.asks(),
                        List.of(library));
        return new Detection(
                new ProjectKind("node", "Node"),
                findings,
                List.of(nodeTool, managed.tool()),
                reached.notes());
    }

    @Override
    public Resolution resolve(Path directory, Path home, List<Finding> findings, List<Tool> tools) {
        return vendors.ask(fetch -> new ToolResolver(fetch).resolve(findings, tools));
    }

    @Override
    public List<File> configure(List<Repository> repositories) {
        return configure(repositories, Extension.NONE);
    }

    @Override
    public List<File> configure(List<Repository> repositories, Extension extension) {
        return NpmrcFile.of(repositories, NpmExtension.scopes(extension, repositories));
    }

    // npm compiles a checkout that holds this file, whatever its package.json says.
    private static Optional<Place> ownAddon(Checkout checkout) {
        Path file = checkout.file("binding.gyp");
        return Files.isRegularFile(file) ? Optional.of(checkout.at(file, 1)) : Optional.empty();
    }

    private static List<Finding> compiler(Place at) {
        String note = "an addon is compiled when it is installed";
        return List.of(
                Answers.imagePackage("python3", at, note),
                Answers.imagePackage("make", at, note),
                Answers.imagePackage(ToolResolver.COMPILER, at, note));
    }
}
