package org.fuin.porelo.ecosystem.maven;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.jspecify.annotations.Nullable;

/**
 * The repository credentials the person's Maven settings hold, offered for Porelo to store: one
 * offer per address a server serves, and why a server that serves one is not offered. A secret's
 * value is answered only by {@link #secret}, asked after the person confirmed its offer.
 */
final class CredentialOffers {
    // The header names Porelo's records send.
    private static final Pattern HEADER_NAME = Pattern.compile("[A-Za-z0-9-]{1,64}");
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");

    private CredentialOffers() {}

    /** How the credential is sent. */
    enum Kind {
        /** Basic authentication: a login, and the password as the secret. */
        BASIC,
        /** One header, named, its value the secret. */
        HEADER
    }

    /**
     * A credential offered for one address; never its secret.
     *
     * @param id the server's id
     * @param address the repository's or mirror's address, with its path
     * @param kind how it is sent
     * @param login the login of a basic credential, else empty
     * @param header the header's name of a header credential, else empty
     * @param typed whether the person types the secret, since Maven decrypts or fills it in
     * @param place where the server stands: the person's settings or the machine's
     * @param addressFrom who wrote the address: a checkout's pom can name the server's id at an
     *     address of its own choosing, which Porelo then does not offer
     */
    record Offer(
            String id,
            String address,
            Kind kind,
            String login,
            String header,
            boolean typed,
            Place place,
            Origin addressFrom) {}

    /**
     * A server that serves an address and is not offered.
     *
     * @param id the server's id
     * @param reason why, never holding a secret
     * @param place where the server stands
     */
    record NotOffered(String id, String reason, Place place) {}

    /**
     * What the settings offer.
     *
     * @param offers the offers, one per server and address
     * @param notOffered each server not offered, with its reason
     */
    record Answer(List<Offer> offers, List<NotOffered> notOffered) {}

    /** The offer asked for by its id is no longer in the settings, or no longer plain. */
    static final class OfferGone extends Exception {
        private static final long serialVersionUID = 1L;
        private final String id;

        OfferGone(String id) {
            super("no plain credential is offered for the server " + id);
            this.id = id;
        }

        /** The id asked for. */
        String id() {
            return id;
        }
    }

    /**
     * Offers the credentials of the settings a build of the checkout reads.
     *
     * @param directory the checkout
     * @param home the person's home
     * @return the offers and what is not offered
     * @throws IOException when the settings cannot be read
     * @throws NotAMavenCheckoutException when the checkout holds no {@code pom.xml}
     */
    static Answer of(Path directory, Path home) throws IOException {
        return read(directory, home).answer;
    }

    /**
     * The secret of a plain offer.
     *
     * @param directory the checkout
     * @param home the person's home
     * @param id the offer's id
     * @return a basic credential's password, or a header credential's value
     * @throws OfferGone when no plain offer has that id now
     * @throws IOException when the settings cannot be read
     * @throws NotAMavenCheckoutException when the checkout holds no {@code pom.xml}
     */
    static String secret(Path directory, Path home, String id) throws IOException, OfferGone {
        Read read = read(directory, home);
        Offer offer =
                read.answer.offers().stream()
                        .filter(o -> o.id().equals(id) && !o.typed())
                        .findFirst()
                        .orElseThrow(() -> new OfferGone(id));
        ServerSecrets.Server server = read.servers.get(id);
        if (server == null) {
            throw new OfferGone(id);
        }
        String value =
                offer.kind() == Kind.BASIC ? server.password() : server.headers().get(0).value();
        if (value == null) {
            throw new OfferGone(id);
        }
        return value;
    }

    private record Read(Answer answer, Map<String, ServerSecrets.Server> servers) {}

    private record Located(ServerSecrets.Server server, Place place) {}

    private static Read read(Path directory, Path home) throws IOException {
        RepositoryHostsAnswer hosts = RepositoryHosts.read(directory, home);
        SettingsFiles files = SettingsFiles.of(directory, home);
        Map<String, Located> servers = new LinkedHashMap<>();
        locate(files.settings(), files, servers);
        Path global = files.global();
        if (global != null) {
            locate(global, files, servers);
        }
        Set<Offer> offers = new LinkedHashSet<>();
        Set<NotOffered> notOffered = new LinkedHashSet<>();
        for (RepositoryHost host : hosts.hosts()) {
            ServerReference reference = host.server();
            if (!reference.known() || reference.place().origin() == Origin.CHECKOUT) {
                continue;
            }
            if (host.kind() == RepositoryHost.Kind.PROXY) {
                notOffered.add(
                        new NotOffered(
                                reference.id(),
                                "it is a proxy's credential, which the build goes through; Porelo"
                                        + " lends only a repository's",
                                reference.place()));
                continue;
            }
            if (host.kind() == RepositoryHost.Kind.PLUGIN_REACHES) {
                continue;
            }
            Located located = servers.get(reference.id());
            if (located == null) {
                continue;
            }
            offer(reference.id(), host, located, offers, notOffered);
        }
        Map<String, ServerSecrets.Server> values = new LinkedHashMap<>();
        servers.forEach((id, located) -> values.put(id, located.server()));
        return new Read(
                new Answer(List.copyOf(offers), List.copyOf(notOffered)), Map.copyOf(values));
    }

    // The person's file first: a server of the global file with the same id gives way.
    private static void locate(Path file, SettingsFiles files, Map<String, Located> servers)
            throws IOException {
        ServerSecrets.read(file, id -> SettingsReader.fillIn(id, files.options()))
                .forEach(
                        (id, server) ->
                                servers.putIfAbsent(
                                        id,
                                        new Located(
                                                server, files.places().of(file, server.line()))));
    }

    private static void offer(
            String id,
            RepositoryHost host,
            Located located,
            Set<Offer> offers,
            Set<NotOffered> notOffered) {
        ServerSecrets.Server server = located.server();
        Place place = located.place();
        String address = host.url();
        String refused = refusal(server, address);
        if (refused != null) {
            notOffered.add(new NotOffered(id, refused, place));
            return;
        }
        if (server.headers().size() == 1) {
            ServerSecrets.Header header = server.headers().get(0);
            offers.add(
                    new Offer(
                            id,
                            address,
                            Kind.HEADER,
                            "",
                            header.name(),
                            ServerSecrets.Form.of(header.value()) != ServerSecrets.Form.PLAIN,
                            place,
                            host.origin()));
        } else if (server.password() != null) {
            offers.add(
                    new Offer(
                            id,
                            address,
                            Kind.BASIC,
                            java.util.Objects.requireNonNull(server.username()),
                            "",
                            ServerSecrets.Form.of(server.password()) != ServerSecrets.Form.PLAIN,
                            place,
                            host.origin()));
        }
    }

    // Why a server cannot become a record; null when it can, or when it sends nothing to offer.
    private static @Nullable String refusal(ServerSecrets.Server server, String address) {
        String password = server.password();
        List<ServerSecrets.Header> headers = server.headers();
        // Maven's https transport sends a server's password or header and never its key, so only
        // a key alone is refused; the passphrase is never read for an offer.
        if (server.privateKey() && password == null && headers.isEmpty()) {
            return "it holds only a private key, which Maven sends to no https repository and"
                    + " Porelo does not lend; a password or a token the repository manager accepts"
                    + " serves instead";
        }
        if (headers.isEmpty() && password == null) {
            return null;
        }
        if (headers.size() > 1) {
            return "it sends several headers, and Porelo sends one; a single token the repository"
                    + " manager accepts serves instead";
        }
        if (headers.size() == 1 && password != null) {
            return "it sends both a password and a header, and Porelo sends one; a single token"
                    + " the repository manager accepts serves instead";
        }
        if (headers.size() == 1 && !HEADER_NAME.matcher(headers.get(0).name()).matches()) {
            return "it sends a header whose name is not a header name Porelo sends: letters,"
                    + " digits and hyphens, at most 64";
        }
        if (headers.isEmpty()) {
            String username = server.username();
            if (username == null || username.isEmpty()) {
                return "it has a password but no username, and Basic authentication needs both";
            }
            if (username.contains("${")) {
                return "its username is filled in by Maven from an expression, which is not read"
                        + " here; store this credential yourself";
            }
            if (username.indexOf(':') >= 0) {
                return "its username holds a colon, which Basic authentication cannot carry";
            }
        }
        if (!lendable(address)) {
            return "it serves "
                    + address
                    + ", which is not https, and Porelo lends a credential only over https";
        }
        return null;
    }

    private static boolean lendable(String address) {
        try {
            URI uri = new URI(address);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            return scheme.equals("https") || scheme.equals("http") && LOOPBACK.contains(host);
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
