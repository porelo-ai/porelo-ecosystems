package org.fuin.porelo.ecosystem.maven;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.fuin.porelo.ecosystem.shared.PropertiesFile;

/** What the Maven wrapper's properties say, read with the parser the wrapper itself uses. */
final class WrapperProperties {
    /** Where the wrapper keeps them, from a checkout's root. */
    static final String FILE = ".mvn/wrapper/maven-wrapper.properties";

    private static final String URL = "distributionUrl";

    private final PropertiesFile properties;

    private WrapperProperties(PropertiesFile properties) {
        this.properties = properties;
    }

    /** The checkout's wrapper properties, or none when they are missing or cannot be read. */
    static Optional<WrapperProperties> read(Path checkout) {
        return PropertiesFile.read(checkout.resolve(FILE)).map(WrapperProperties::new);
    }

    /** Whether the checkout holds the file but it is too large or cannot be read. */
    static boolean unreadable(Path checkout) {
        return Files.isRegularFile(checkout.resolve(FILE)) && read(checkout).isEmpty();
    }

    /** The URL the wrapper fetches Maven from, if one is set. */
    Optional<String> url() {
        return properties.value(URL);
    }

    /** Whether the wrapper is the script alone, which fetches with its own tools. */
    boolean onlyScript() {
        return properties.value("distributionType").filter("only-script"::equals).isPresent();
    }

    /**
     * Whether the wrapper checks the archive's digest, which the script does only for one given.
     */
    boolean checksDigest() {
        return properties.value("distributionSha256Sum").isPresent();
    }

    /** The line, counted from 1, where the URL's entry starts, or 0 when none is found. */
    int urlLine() {
        return properties.line(URL);
    }
}
