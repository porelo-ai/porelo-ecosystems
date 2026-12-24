package org.fuin.porelo.ecosystem.shared;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Optional;
import org.fuin.porelo.forge.http.Route;

/** A vendor's JSON answer, read only as far as it is shaped as measured. */
public final class VendorJson {
    /** A file of a release on GitHub, whose digest stands beside the archive. */
    static final Route GITHUB_DOWNLOAD =
            new Route("github-download", "GET", "/{owner}/{repo}/releases/download/{tag}/{file}");

    private static final String SHA256 = "sha256:";

    private VendorJson() {}

    /**
     * Asks a vendor.
     *
     * @param fetch how an address is read
     * @param route what is asked, without what this one request names
     * @param uri the address
     * @return its answer
     * @throws ToolUnavailable when it does not answer, or answers no JSON
     */
    public static JsonNode parse(VendorFetch fetch, Route route, URI uri) {
        try {
            return JsonNode.parseUnambiguous(fetch.answer(route, uri));
        } catch (IOException e) {
            throw new ToolUnavailable(uri.getHost() + " answered no JSON", e);
        }
    }

    /**
     * The text a vendor's answer must hold.
     *
     * @param node where it stands
     * @param path the names to it
     * @return the text
     * @throws ToolUnavailable when there is none
     */
    public static String text(JsonNode node, String... path) {
        return node.at(path).flatMap(JsonNode::text).orElseThrow(VendorJson::otherShape);
    }

    /**
     * The digest GitHub names for a release's asset.
     *
     * @param asset the asset
     * @return its SHA-256, or empty for a release from before GitHub named any
     * @throws ToolUnavailable when it is one of another kind
     */
    public static Optional<String> githubDigest(JsonNode asset) {
        return asset.at("digest")
                .flatMap(JsonNode::text)
                .map(
                        named -> {
                            if (!named.startsWith(SHA256)) {
                                throw new ToolUnavailable("a digest of another kind");
                            }
                            return named.substring(SHA256.length());
                        });
    }

    /**
     * The asset of a release on GitHub by its exact name.
     *
     * @param release the release
     * @param name the asset's name
     * @return it, or empty when the release holds none
     */
    public static Optional<JsonNode> asset(JsonNode release, String name) {
        return release.at("assets").stream()
                .flatMap(assets -> assets.items().stream())
                .filter(asset -> text(asset, "name").equals(name))
                .findFirst();
    }

    static URI address(String url) {
        try {
            return new URI(url);
        } catch (URISyntaxException e) {
            throw new ToolUnavailable("a vendor named a file at no address");
        }
    }

    static ToolUnavailable otherShape() {
        return new ToolUnavailable("a vendor's answer is not shaped as measured");
    }
}
