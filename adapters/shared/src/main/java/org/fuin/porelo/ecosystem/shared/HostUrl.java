package org.fuin.porelo.ecosystem.shared;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;

/**
 * A URL reduced to what may be shown: user info, query and fragment can hold secrets.
 *
 * @param host its host, in lower case
 * @param url the address without what may be secret
 */
public record HostUrl(String host, String url) {
    /**
     * Reads an address.
     *
     * @param written the address as written
     * @return it, or empty when it names no host
     */
    public static Optional<HostUrl> parse(String written) {
        try {
            URI uri = new URI(written.strip());
            String host = uri.getHost();
            if (host == null
                    || uri.getScheme() == null
                    || uri.getScheme().equalsIgnoreCase("file")) {
                return Optional.empty();
            }
            String port = uri.getPort() < 0 ? "" : ":" + uri.getPort();
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            return Optional.of(
                    new HostUrl(
                            host.toLowerCase(Locale.ROOT),
                            uri.getScheme() + "://" + host + port + path));
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
    }

    /**
     * Whether an address names a file of the machine.
     *
     * @param written the address as written
     * @return true when so
     */
    public static boolean isLocalFile(String written) {
        return written.strip().toLowerCase(Locale.ROOT).startsWith("file:");
    }
}
