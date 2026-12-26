package org.fuin.porelo.ecosystem.shared;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A tool's archive as its vendor names it, holding only what is safe to write into lines a build
 * runs as root.
 *
 * @param version The exact version.
 * @param url Where it is fetched from, by {@code https} from one of the hosts.
 * @param digest Its hex digest, from the same source as the archive.
 * @param hosts The hosts it may come from, as the adapter knows its vendor, each with its port when
 *     that is not the default.
 */
public record ToolDownload(String version, String url, String digest, Set<String> hosts)
        implements ToolSource {
    private static final Pattern VERSION = Pattern.compile("[0-9A-Za-z][0-9A-Za-z.+_-]{0,39}");
    private static final Pattern URL = Pattern.compile("[0-9A-Za-z.~%/+:_-]{1,300}");
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}|[0-9a-f]{128}");

    /** Takes what a vendor answered only when each part holds what it should. */
    public ToolDownload {
        if (!VERSION.matcher(version).matches()) {
            throw new ToolUnavailable("a version that is no plain version");
        }
        if (!URL.matcher(url).matches() || !fromOneOf(hosts, url)) {
            throw new ToolUnavailable("an address that is no known download");
        }
        if (!DIGEST.matcher(digest).matches()) {
            throw new ToolUnavailable("a digest that is no hex digest");
        }
        hosts = Set.copyOf(hosts);
    }

    @Override
    public List<ToolDownload> downloads() {
        return List.of(this);
    }

    /**
     * The command that checks this digest.
     *
     * @return {@code sha256sum} or {@code sha512sum}
     */
    public String checkCommand() {
        return digest.length() == 64 ? "sha256sum" : "sha512sum";
    }

    private static boolean fromOneOf(Set<String> hosts, String url) {
        try {
            URI uri = new URI(url);
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null) {
                return false;
            }
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            String named = uri.getPort() == -1 ? host : host + ":" + uri.getPort();
            return hosts.stream().anyMatch(known -> known.toLowerCase(Locale.ROOT).equals(named));
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }
}
