package org.fuin.porelo.ecosystem.maven;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.jspecify.annotations.Nullable;

/**
 * The settings files Maven reads for a checkout, as a build would find them.
 *
 * @param checkout the checkout, absolute
 * @param home the person's home, absolute
 * @param options what the checkout passes Maven
 * @param settings the settings file Maven reads: the one {@code -s} names, else the person's
 * @param global the global settings file, null when there is none
 * @param places where each file stands
 */
record SettingsFiles(
        Path checkout,
        Path home,
        MavenOptions options,
        Path settings,
        @Nullable Path global,
        Places places) {
    private static final Pattern WRAPPER_DISTRIBUTION =
            Pattern.compile(".*/(apache-maven-[^/\\s]+?)\\.(?:zip|tar\\.gz)");

    /**
     * Finds the settings files for a checkout and a home.
     *
     * @param checkout the checkout
     * @param home the person's home
     * @return the files, which need not exist
     * @throws IOException when the wrapper's installation cannot be searched
     */
    static SettingsFiles of(Path checkout, Path home) throws IOException {
        Path absoluteHome = home.toAbsolutePath();
        Path absoluteCheckout = checkout.toAbsolutePath();
        MavenOptions options = MavenOptions.read(absoluteCheckout);
        // Maven reads only the file -s names: the config's, else the one the checkout's workflow
        // passes.
        String named = options.settings();
        if (named == null) {
            named =
                    OwnSettings.of(absoluteCheckout, options)
                            .finding()
                            .map(Finding::value)
                            .orElse(null);
        }
        Path settingsFile =
                named == null
                        ? absoluteHome.resolve(".m2").resolve("settings.xml")
                        : absoluteCheckout.resolve(named);
        String namedGlobal = options.globalSettings();
        Places places =
                namedGlobal == null
                        ? new Places(absoluteCheckout, absoluteHome, settingsFile)
                        : new Places(
                                absoluteCheckout,
                                absoluteHome,
                                settingsFile,
                                absoluteCheckout.resolve(namedGlobal));
        Path globalFile =
                namedGlobal != null
                        ? absoluteCheckout.resolve(namedGlobal)
                        : wrapperSettings(absoluteCheckout, absoluteHome);
        return new SettingsFiles(
                absoluteCheckout, absoluteHome, options, settingsFile, globalFile, places);
    }

    // The installation the wrapper unpacked, as the only one a home holds for a build to use.
    private static @Nullable Path wrapperSettings(Path checkout, Path home) throws IOException {
        Optional<Matcher> named =
                WrapperProperties.read(checkout)
                        .flatMap(WrapperProperties::url)
                        .map(WRAPPER_DISTRIBUTION::matcher)
                        .filter(Matcher::matches);
        if (named.isEmpty()) {
            return null;
        }
        Matcher name = named.get();
        Path unpacked = home.resolve(".m2/wrapper/dists").resolve(name.group(1));
        if (!Files.isDirectory(unpacked)) {
            return null;
        }
        try (Stream<Path> files = Files.find(unpacked, 4, SettingsFiles::isConfSettings)) {
            return files.sorted().findFirst().orElse(null);
        }
    }

    private static boolean isConfSettings(Path file, BasicFileAttributes attributes) {
        return attributes.isRegularFile() && file.endsWith("conf/settings.xml");
    }
}
