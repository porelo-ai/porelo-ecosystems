package org.fuin.porelo.ecosystem.shared;

import java.io.IOException;
import java.net.URI;
import java.util.Optional;
import org.fuin.porelo.forge.http.Route;

/** Reads an address's text from a tool's vendor. */
public interface VendorFetch {
    /**
     * Reads an address.
     *
     * @param route what is asked, without what this one request names
     * @param uri the address
     * @return its text
     * @throws IOException when it does not answer as it should; its message goes into a draft, so
     *     it holds nothing of a proxy setting
     */
    String text(Route route, URI uri) throws IOException;

    /**
     * Reads an address, a failure saying the host and what came of it.
     *
     * @param route what is asked, without what this one request names
     * @param uri the address
     * @return its text
     * @throws ToolUnavailable when it does not answer as it should
     */
    default String answer(Route route, URI uri) {
        try {
            return text(route, uri);
        } catch (IOException e) {
            throw unavailable(uri, e);
        }
    }

    /**
     * Reads a file its vendor may not have.
     *
     * @param route what is asked, without what this one request names
     * @param uri the address
     * @return its text, or empty when the vendor answers that there is no such file
     * @throws ToolUnavailable when it does not answer as it should otherwise
     */
    default Optional<String> answerIfThere(Route route, URI uri) {
        try {
            return Optional.of(text(route, uri));
        } catch (IOException e) {
            if (e instanceof VendorRefused refused && refused.status() == VendorRefused.NOT_FOUND) {
                return Optional.empty();
            }
            throw unavailable(uri, e);
        }
    }

    private static ToolUnavailable unavailable(URI uri, IOException e) {
        String why = e.getMessage();
        return new ToolUnavailable(
                e instanceof VendorRefused && why != null
                        ? why
                        : uri.getHost() + " did not answer" + (why == null ? "" : ": " + why),
                e);
    }
}
