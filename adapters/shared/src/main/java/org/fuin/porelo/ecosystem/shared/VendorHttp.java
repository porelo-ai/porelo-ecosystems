package org.fuin.porelo.ecosystem.shared;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.ProtocolException;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import javax.net.ssl.SSLException;
import org.fuin.porelo.ecosystem.api.EcosystemProtocol;
import org.fuin.porelo.forge.http.Http;
import org.fuin.porelo.forge.http.HttpObserver;
import org.fuin.porelo.forge.http.Observed;
import org.fuin.porelo.forge.http.Retry;
import org.fuin.porelo.forge.http.Route;
import org.fuin.porelo.wire.LimitFactors;

/**
 * The one place in the adapter that opens a connection. One instance serves one call: its limit
 * runs from when it is made.
 */
public final class VendorHttp implements VendorFetch, AutoCloseable {
    private static final Duration PER_REQUEST =
            Duration.ofSeconds(EcosystemProtocol.RESOLVE_REQUEST_SECONDS);
    private static final Duration PER_CALL =
            Duration.ofSeconds(EcosystemProtocol.RESOLVE_CALL_SECONDS);
    // Porelo counts from before the adapter does, and drops every finding of a call that is late.
    private static final Duration TO_ANSWER = Duration.ofSeconds(2);

    private static final int MOST_TRIES = 4;
    private static final Duration FIRST_WAIT = Duration.ofSeconds(1);

    /** The most an answer may hold. */
    public static final int MOST_BYTES = 16 * 1024 * 1024;

    private static final List<String> PROXY_NAMES =
            List.of("HTTPS_PROXY", "https_proxy", "HTTP_PROXY", "http_proxy");

    private final String agent;
    private final Set<String> schemes;
    private final HttpClient client;
    private final Duration perRequest;
    private final long deadline;
    private final HttpObserver observer;
    private final List<Pattern> ofTheProxy;
    private final Retry retry;
    private final Map<String, IOException> givenUp = new HashMap<>();

    /**
     * Connects as the person's own settings say.
     *
     * @param agent The adapter's package name, which a vendor reads as who asks; never blank.
     * @param proxies The proxy variables passed in, by name; never read from the environment.
     * @param limits The factors Porelo passed; a request's and a call's limit follow {@code
     *     services}, the tries and the waits between them {@code retries}.
     * @param observer Is told of each request.
     * @throws ToolUnavailable when a proxy variable cannot be read
     * @throws IllegalArgumentException when the agent is blank
     */
    public VendorHttp(
            String agent, Map<String, String> proxies, LimitFactors limits, HttpObserver observer) {
        this(agent, proxies, limits, Set.of("https"), observer);
    }

    VendorHttp(
            String agent,
            Map<String, String> proxies,
            LimitFactors limits,
            Set<String> schemes,
            HttpObserver observer) {
        this(
                agent,
                proxies,
                limits.services(PER_REQUEST),
                callLimit(limits),
                tries(limits),
                limits.retryPause(FIRST_WAIT),
                schemes,
                observer);
    }

    VendorHttp(
            String agent,
            Map<String, String> proxies,
            Duration perRequest,
            Duration perCall,
            Set<String> schemes,
            HttpObserver observer) {
        this(agent, proxies, perRequest, perCall, 1, Duration.ZERO, schemes, observer);
    }

    // The schemes a URL may have: a vendor is asked by https only, a loopback server also by http.
    VendorHttp(
            String agent,
            Map<String, String> proxies,
            Duration perRequest,
            Duration perCall,
            int tries,
            Duration firstWait,
            Set<String> schemes,
            HttpObserver observer) {
        if (agent.isBlank()) {
            throw new IllegalArgumentException("a vendor is told who asks");
        }
        this.agent = agent;
        this.schemes = Set.copyOf(schemes);
        this.perRequest = perRequest;
        this.observer = observer;
        this.retry = new Retry(tries, firstWait, perCall);
        this.ofTheProxy = ofTheProxy(proxies);
        this.deadline = System.nanoTime() + perCall.toNanos();
        this.client =
                HttpClient.newBuilder()
                        .connectTimeout(perRequest)
                        .followRedirects(HttpClient.Redirect.NORMAL)
                        .proxy(selector(proxies))
                        .build();
    }

    /** How often one read is tried: a factor may lower it, and never asks a vendor more often. */
    static int tries(LimitFactors limits) {
        return Math.min(MOST_TRIES, limits.tries(MOST_TRIES));
    }

    /** How long a call's requests may take together: less than Porelo waits for the answer. */
    static Duration callLimit(LimitFactors limits) {
        return limits.services(PER_CALL).minus(limits.services(TO_ANSWER));
    }

    @Override
    public String text(Route route, URI uri) throws IOException {
        if (uri.getScheme() == null
                || !schemes.contains(uri.getScheme().toLowerCase(Locale.ROOT))
                || uri.getHost() == null) {
            throw new IOException("an address that is no https address of a host");
        }
        String host = host(uri).toLowerCase(Locale.ROOT);
        IOException before = givenUp.get(host);
        if (before != null) {
            throw with(before, "; not asked again");
        }
        long started = System.nanoTime();
        AtomicInteger asked = new AtomicInteger();
        // A wait is begun only when a whole try still fits after it.
        long left = Math.max(0, deadline - started - perRequest.toNanos());
        try {
            return retry.call(
                    Duration.ofNanos(left),
                    VendorHttp::again,
                    () -> {
                        asked.incrementAndGet();
                        return once(route, uri);
                    });
        } catch (IOException e) {
            Duration took = Duration.ofNanos(System.nanoTime() - started);
            IOException told =
                    asked.get() == 1
                            ? e
                            : with(
                                    e,
                                    "; asked "
                                            + asked
                                            + " times in "
                                            + took.plusMillis(999).toSeconds()
                                            + " s");
            // Its tries are used up, or the wait it asks for is longer than the call.
            if (again(e).again()) {
                givenUp.put(host, told);
            }
            throw told;
        }
    }

    // A timeout is not tried again: it would use up the time of the tools looked up after it.
    private static Retry.Again again(Exception failure) {
        return switch (failure) {
            case VendorRefused refused -> refused.again();
            case Lost lost -> Retry.Again.YES;
            default -> Retry.Again.NO;
        };
    }

    private static IOException with(IOException failure, String words) {
        return failure instanceof VendorRefused refused
                ? refused.with(words)
                : new IOException(failure.getMessage() + words, failure);
    }

    // The whole exchange counts, redirects and body too: the client's own timeout ends at headers.
    private String once(Route route, URI uri) throws IOException {
        long left = Math.min(perRequest.toNanos(), deadline - System.nanoTime());
        if (left <= 0) {
            throw new IOException("the call's time is up");
        }
        try (Observed observed = Http.observe(observer, route, host(uri), port(uri))) {
            Coming coming = new Coming();
            try {
                HttpResponse<byte[]> response = send(uri, observed.headers(), coming, left);
                coming.tell(observed);
                if (response.statusCode() != 200) {
                    String answering = response.uri().getHost();
                    throw VendorRefused.of(
                            answering == null ? host(uri) : answering,
                            response.statusCode(),
                            response.headers(),
                            response.body(),
                            Instant.now(),
                            this::namesTheProxy);
                }
                return new String(response.body(), StandardCharsets.UTF_8);
            } catch (TimeoutException e) {
                coming.tellFailed(observed, e);
                throw new IOException("no answer in time", e);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause() == null ? e : e.getCause();
                coming.tellFailed(observed, cause);
                throw lost(cause, coming)
                        ? new Lost(kind(cause), cause)
                        : new IOException(kind(cause), cause);
            } catch (InterruptedException e) {
                coming.tellFailed(observed, e);
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            } catch (RuntimeException e) {
                coming.tellFailed(observed, e);
                throw e;
            }
        }
    }

    // Of the client's failures, each that another try may not meet again.
    private static boolean lost(Throwable failure, Coming coming) {
        return switch (failure) {
            case HttpTimeoutException e -> false;
            case ProtocolException e -> false;
            // Without a network no name is found, and each host would cost every wait.
            case ConnectException e -> !(e.getCause() instanceof UnresolvedAddressException);
            // A certificate stays as it is; only a handshake the other side left is a lost one.
            case SSLException e -> "Remote host terminated the handshake".equals(e.getMessage());
            case IOException e -> coming.bytes() <= MOST_BYTES;
            default -> false;
        };
    }

    /** The connection was refused or ended before the whole answer came. */
    private static final class Lost extends IOException {
        private static final long serialVersionUID = 1L;

        private Lost(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private String kind(Throwable failure) {
        String kind = failure.getClass().getSimpleName();
        String message = VendorRefused.shown(String.valueOf(failure.getMessage()));
        return failure.getMessage() == null || message.isEmpty() || namesTheProxy(message)
                ? kind
                : kind + ": " + message;
    }

    // Porelo refuses a whole answer that repeats a proxy setting, and a password can stand in it.
    private boolean namesTheProxy(String text) {
        return ofTheProxy.stream().anyMatch(part -> part.matcher(text).find());
    }

    private static List<Pattern> ofTheProxy(Map<String, String> proxies) {
        List<String> parts = new ArrayList<>();
        for (String name : PROXY_NAMES) {
            String written = proxies.get(name);
            if (written == null || written.isBlank()) {
                continue;
            }
            String address = written.strip().replaceFirst("^[^:/]*://", "");
            int at = address.lastIndexOf('@');
            if (at >= 0) {
                String user = address.substring(0, at);
                parts.add(user);
                parts.addAll(List.of(user.split(":", 2)));
                try {
                    parts.addAll(
                            List.of(URLDecoder.decode(user, StandardCharsets.UTF_8).split(":", 2)));
                } catch (IllegalArgumentException e) {
                    // What does not decode is looked for as written only.
                }
            }
            parts.add(address.substring(at + 1).replaceFirst("(:\\d+)?(/.*)?$", ""));
        }
        // As a word of its own: a password of one letter stands in every other one.
        return parts.stream()
                .filter(part -> !part.isBlank())
                .distinct()
                .map(
                        part ->
                                Pattern.compile(
                                        "(?<![A-Za-z0-9])"
                                                + Pattern.quote(part)
                                                + "(?![A-Za-z0-9])",
                                        Pattern.CASE_INSENSITIVE))
                .toList();
    }

    private HttpResponse<byte[]> send(
            URI uri, Map<String, String> headers, Coming coming, long nanos)
            throws TimeoutException, ExecutionException, InterruptedException {
        HttpRequest.Builder request =
                HttpRequest.newBuilder(uri).timeout(perRequest).header("User-Agent", agent).GET();
        headers.forEach(request::setHeader);
        CompletableFuture<HttpResponse<byte[]>> exchange =
                client.sendAsync(
                        request.build(),
                        coming.of(
                                HttpResponse.BodyHandlers.limiting(
                                        HttpResponse.BodyHandlers.ofByteArray(), MOST_BYTES)));
        try {
            return exchange.get(nanos, TimeUnit.NANOSECONDS);
        } finally {
            // Ends what was given up; an exchange that is over stays as it is.
            exchange.cancel(true);
        }
    }

    // As Http.send reports it: an IPv6 host stands in brackets only inside an address.
    static String host(URI uri) {
        String host = uri.getHost();
        return host.startsWith("[") ? host.substring(1, host.length() - 1) : host;
    }

    // As Http.send reports it: -1 would say that there is none.
    static int port(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    /** Ends what the call left open; the adapter's process may serve another. */
    @Override
    public void close() {
        client.shutdownNow();
    }

    /** Chooses per host, as the person's {@code NO_PROXY} says. */
    static ProxySelector selector(Map<String, String> proxies) {
        Optional<InetSocketAddress> address = proxy(proxies);
        List<String> direct =
                Arrays.stream(
                                proxies.getOrDefault(
                                                "NO_PROXY", proxies.getOrDefault("no_proxy", ""))
                                        .split(","))
                        .map(name -> name.strip().toLowerCase(Locale.ROOT))
                        .filter(name -> !name.isEmpty())
                        .toList();
        return new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                return address.isEmpty() || uri.getHost() != null && namedIn(direct, uri.getHost())
                        ? List.of(Proxy.NO_PROXY)
                        : List.of(new Proxy(Proxy.Type.HTTP, address.get()));
            }

            @Override
            public void connectFailed(URI uri, SocketAddress where, IOException why) {
                // A request says its own failure.
            }
        };
    }

    private static boolean namedIn(List<String> direct, String host) {
        String name = host.toLowerCase(Locale.ROOT);
        return direct.stream()
                .map(entry -> entry.startsWith(".") ? entry.substring(1) : entry)
                .anyMatch(
                        entry ->
                                entry.equals("*")
                                        || name.equals(entry)
                                        || name.endsWith("." + entry));
    }

    /**
     * The proxy's address alone: what it says of a user stays out of every answer.
     *
     * @throws ToolUnavailable when it cannot be read, without saying what it holds
     */
    static Optional<InetSocketAddress> proxy(Map<String, String> proxies) {
        for (String name : PROXY_NAMES) {
            String written = proxies.get(name);
            if (written != null && !written.isBlank()) {
                URI uri = readable(name, written);
                int port = uri.getPort() == -1 ? 80 : uri.getPort();
                // A written proxy is taken or refused, never passed by for a direct connection.
                if (uri.getHost() == null || port < 1 || port > 65_535) {
                    throw new ToolUnavailable(name + " could not be read");
                }
                return Optional.of(
                        InetSocketAddress.createUnresolved(
                                uri.getHost().toLowerCase(Locale.ROOT), port));
            }
        }
        return Optional.empty();
    }

    // The cause's message would quote a password, so it goes no further.
    private static URI readable(String name, String written) {
        try {
            return new URI(written.contains("://") ? written : "http://" + written);
        } catch (java.net.URISyntaxException e) {
            throw new ToolUnavailable(name + " could not be read");
        }
    }
}
