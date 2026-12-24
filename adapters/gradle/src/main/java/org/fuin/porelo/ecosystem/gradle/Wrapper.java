package org.fuin.porelo.ecosystem.gradle;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.shared.PropertiesFile;

/**
 * The Gradle a checkout's wrapper brings, and where it looks for it.
 *
 * @param url the address of its distribution, as written
 * @param line the line of the address
 * @param digest the SHA-256 the checkout pins, if any
 * @param standardFolder whether it unpacks where it does by default, below the home
 */
record Wrapper(String url, int line, Optional<String> digest, boolean standardFolder) {
    /** Where the wrapper's properties stand. */
    static final String FILE = "gradle/wrapper/gradle-wrapper.properties";

    private static final String DISTS = "wrapper/dists";
    private static final String USER_HOME = "GRADLE_USER_HOME";
    private static final Pattern ARCHIVE =
            Pattern.compile("/(gradle-([0-9][0-9A-Za-z.+-]{0,39}?)-(?:bin|all))\\.zip$");

    /** The wrapper of a checkout, when it has one that names a distribution. */
    static Optional<Wrapper> of(Path checkout) {
        if (!Files.isRegularFile(checkout.resolve("gradlew"))) {
            return Optional.empty();
        }
        return PropertiesFile.read(checkout.resolve(FILE)).flatMap(Wrapper::of);
    }

    private static Optional<Wrapper> of(PropertiesFile file) {
        boolean standard =
                Stream.of("distributionBase", "zipStoreBase")
                                .allMatch(
                                        key -> file.value(key).orElse(USER_HOME).equals(USER_HOME))
                        // The mark that it is unpacked stands beside the archive.
                        && Stream.of("distributionPath", "zipStorePath")
                                .allMatch(key -> file.value(key).orElse(DISTS).equals(DISTS));
        return file.value("distributionUrl")
                .map(
                        url ->
                                new Wrapper(
                                        url,
                                        file.line("distributionUrl"),
                                        file.value("distributionSha256Sum"),
                                        standard));
    }

    /** The version, as the archive's name says it. */
    Optional<String> version() {
        return archive().map(name -> name.group(2));
    }

    /**
     * The folder the wrapper unpacks its distribution into, below its own: the archive's name, and
     * the MD5 of the whole address in base 36.
     */
    Optional<String> folder() {
        return archive().map(name -> name.group(1) + "/" + hash(url));
    }

    /** The name of the archive, beside which the wrapper marks that it is unpacked. */
    Optional<String> archiveName() {
        return archive().map(name -> name.group(1) + ".zip");
    }

    private Optional<Matcher> archive() {
        return Optional.of(ARCHIVE.matcher(url)).filter(Matcher::find);
    }

    private static String hash(String url) {
        try {
            byte[] digest =
                    MessageDigest.getInstance("MD5").digest(url.getBytes(StandardCharsets.UTF_8));
            return new BigInteger(1, digest).toString(Character.MAX_RADIX);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every JDK has MD5", e);
        }
    }
}
