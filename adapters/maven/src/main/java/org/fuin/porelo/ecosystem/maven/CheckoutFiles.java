package org.fuin.porelo.ecosystem.maven;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.jspecify.annotations.Nullable;

/**
 * What the checkout's own files beside the poms say: whether the Maven wrapper runs the build, what
 * it fetches and needs, and the heap Maven itself runs with.
 */
final class CheckoutFiles {
    private static final String WRAPPER = WrapperProperties.FILE;
    private static final String JVM_CONFIG = ".mvn/jvm.config";
    private static final Pattern WRAPPED_MAVEN =
            Pattern.compile("apache-maven-(\\d[^/]*?)-bin\\.(?:zip|tar\\.gz)");

    private final Path checkout;
    private final boolean wrapperRuns;
    private @Nullable Finding maven;
    private final List<Finding> wrapperPackages = new ArrayList<>();
    private final List<Finding> fromFiles = new ArrayList<>();

    CheckoutFiles(Path checkout) {
        this.checkout = checkout;
        wrapperRuns = Files.isRegularFile(checkout.resolve("mvnw"));
        WrapperProperties.read(checkout).ifPresent(this::readWrapper);
        readJvmConfig();
    }

    boolean wrapperRuns() {
        return wrapperRuns;
    }

    /** The Maven version the wrapper fetches, or null when it names none. */
    @Nullable Finding maven() {
        return maven;
    }

    /** What the wrapper needs from the image to fetch Maven. */
    List<Finding> wrapperPackages() {
        return List.copyOf(wrapperPackages);
    }

    /** The wrapper's host and the heap Maven runs with, in that order. */
    List<Finding> findings() {
        return List.copyOf(fromFiles);
    }

    private void readWrapper(WrapperProperties wrapper) {
        Optional<String> written = wrapper.url();
        if (written.isEmpty()) {
            return;
        }
        String url = written.get();
        Place place = new Place(WRAPPER, wrapper.urlLine(), Origin.CHECKOUT);
        if (wrapper.onlyScript() && wrapper.checksDigest() && url.endsWith(".zip")) {
            wrapperPackages.add(
                    Answers.tool(
                            "package.unzip",
                            "unzip",
                            place,
                            "without it the wrapper fetches a tarball, which fails the digest of"
                                    + " this zip"));
        }
        Matcher version = WRAPPED_MAVEN.matcher(url);
        if (version.find()) {
            maven =
                    Answers.tool(
                            "maven.version",
                            version.group(1),
                            place,
                            "the wrapper fetches this version");
        }
        HostUrl.parse(url)
                .ifPresent(
                        host ->
                                fromFiles.add(
                                        Answers.rule(
                                                "host." + host.host(),
                                                host.host(),
                                                place,
                                                "the Maven wrapper fetches Maven from "
                                                        + host.url())));
    }

    private void readJvmConfig() {
        List<String> lines = lines(checkout.resolve(JVM_CONFIG));
        for (int i = 0; i < lines.size(); i++) {
            Matcher heap = TestMemory.HEAP.matcher(lines.get(i));
            if (heap.find()) {
                fromFiles.add(
                        Answers.rule(
                                "memory.maven",
                                heap.group(1) + heap.group(2),
                                new Place(JVM_CONFIG, i + 1, Origin.CHECKOUT),
                                "the heap Maven itself runs with"));
            }
        }
    }

    private static List<String> lines(Path file) {
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        try {
            return Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return List.of();
        }
    }
}
