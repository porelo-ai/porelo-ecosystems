package org.fuin.porelo.ecosystem.gradle;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * The name Porelo declares a repository under, made of its address alone: Gradle's repositories
 * need no name, a task's init script finds each again by its address, and no name of another
 * adapter's ends in such a digest.
 */
final class RepositoryName {
    /** How many digits of the digest a name ends in. */
    static final int DIGITS = 8;

    private static final int LONGEST_HOST = 40;

    private RepositoryName() {}

    /**
     * The name of an address.
     *
     * @param url a plain address with a host
     * @return its name, of letters, digits and dashes
     */
    static String of(String url) {
        URI uri = URI.create(url);
        String host = uri.getHost().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
        return "gradle-"
                + host.substring(0, Math.min(host.length(), LONGEST_HOST))
                + "-"
                + digest(uri);
    }

    // The init script counts the same digest of each repository a build declares.
    private static String digest(URI uri) {
        String port = uri.getPort() < 0 ? "" : ":" + uri.getPort();
        String address =
                (uri.getScheme() + "://" + uri.getHost() + port).toLowerCase(Locale.ROOT)
                        + (uri.getRawPath() == null ? "" : uri.getRawPath()).replaceAll("/+$", "");
        try {
            byte[] digest =
                    MessageDigest.getInstance("SHA-256")
                            .digest(address.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, DIGITS);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every JDK has SHA-256", e);
        }
    }
}
