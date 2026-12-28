package org.fuin.porelo.ecosystem.shared;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.fuin.porelo.ecosystem.api.EcosystemProtocol;
import org.fuin.porelo.forge.http.Http;
import org.fuin.porelo.forge.http.HttpObserver;
import org.fuin.porelo.forge.http.Route;
import org.fuin.porelo.wire.LimitFactors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Harm prevented: one short fault of a vendor leaves a tool out, or its tries use up the time of
 * the tools already found.
 */
@Timeout(60)
class VendorRetryTest {
    private static final Route ROUTE = new Route("vendor", "GET", "/{file}");
    private static final Duration LONG = Duration.ofSeconds(20);
    private static final Duration SOON = Duration.ofMillis(10);

    /** When each request came. */
    private final List<Long> came = new CopyOnWriteArrayList<>();

    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    /** Answers each request with the next status, the last one for good. */
    private URI answering(Map<String, String> headers, int... statuses) {
        server.createContext(
                "/",
                exchange -> {
                    came.add(System.nanoTime());
                    int status = statuses[Math.min(came.size(), statuses.length) - 1];
                    if (status != 200) {
                        headers.forEach(exchange.getResponseHeaders()::add);
                    }
                    byte[] body = "here".getBytes(US_ASCII);
                    exchange.sendResponseHeaders(status, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/file");
    }

    private static VendorHttp http(Duration perRequest, Duration perCall, HttpObserver observer) {
        return new VendorHttp(
                "porelo-ecosystem-test",
                Map.of(),
                perRequest,
                perCall,
                4,
                SOON,
                Set.of("http", "https"),
                observer);
    }

    private static VendorHttp http() {
        return http(Duration.ofSeconds(5), LONG, HttpObserver.NONE);
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503})
    void aServerErrorIsTriedAgain(int status) throws IOException {
        URI uri = answering(Map.of(), status, 200);

        assertThat(http().text(ROUTE, uri)).isEqualTo("here");
        assertThat(came).as("the requests").hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 403, 503})
    void aVendorIsAskedAgainNoSoonerThanItAsks(int status) throws IOException {
        URI uri = answering(Map.of("Retry-After", "1"), status, 200);

        assertThat(http().text(ROUTE, uri)).isEqualTo("here");
        assertThat(came).as("the requests").hasSize(2);
        assertThat(Duration.ofNanos(came.get(1) - came.get(0)))
                .as("between them")
                .isGreaterThanOrEqualTo(Duration.ofSeconds(1));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 429})
    void anotherRefusalIsFinal(int status) {
        URI uri = answering(Map.of(), status, 200);

        assertThatThrownBy(() -> http().text(ROUTE, uri))
                .hasMessage("127.0.0.1 answered " + status);
        assertThat(came).as("the requests").hasSize(1);
    }

    @Test
    void aWaitThatDoesNotFitEndsTheReadAtOnce() {
        URI uri = answering(Map.of("Retry-After", "17"), 429, 200);
        long started = System.nanoTime();

        // 20 s are left, and after 17 s of them a try of 5 s would not fit.
        assertThatThrownBy(() -> http().text(ROUTE, uri))
                .hasMessage("127.0.0.1 answered 429; asked to wait 17 s");
        assertThat(Duration.ofNanos(System.nanoTime() - started))
                .as("no wait was begun")
                .isLessThan(Duration.ofSeconds(10));
        assertThat(came).as("the requests").hasSize(1);
    }

    /** Harm prevented: the next tool asks a vendor again that has just asked to be left alone. */
    @Test
    void aHostThatAsksForALongerWaitIsLeftAlone() {
        URI uri = answering(Map.of("Retry-After", "30"), 429, 200);
        VendorHttp http = http();

        assertThatThrownBy(() -> http.text(ROUTE, uri)).isInstanceOf(VendorRefused.class);
        assertThatThrownBy(() -> http.text(ROUTE, uri))
                .hasMessage("127.0.0.1 answered 429; asked to wait 30 s; not asked again");
        assertThat(came).as("the requests").hasSize(1);
    }

    /** Harm prevented: a start without a network waits for every host's tries. */
    @Test
    void aNameThatIsNotFoundIsAskedOnce() {
        assertThatThrownBy(() -> http().text(ROUTE, URI.create("http://vendor.invalid/")))
                .message()
                .startsWith("ConnectException")
                .doesNotContain("asked");
    }

    @Test
    void aHostWhoseTriesAreUsedUpIsNotAskedAgain() throws IOException {
        URI uri = answering(Map.of(), 503);
        VendorHttp http = http();

        assertThatThrownBy(() -> http.answer(ROUTE, uri))
                .as("what a tool's note says")
                .message()
                .matches("127\\.0\\.0\\.1 answered 503; asked 4 times in \\d+ s");
        assertThatThrownBy(() -> http.answer(ROUTE, uri))
                .as("what the next tool's note says")
                .message()
                .matches("127\\.0\\.0\\.1 answered 503; asked 4 times in \\d+ s; not asked again");
        assertThat(came).as("the requests").hasSize(4);

        HttpServer other = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        other.createContext(
                "/",
                exchange -> {
                    exchange.sendResponseHeaders(200, 1);
                    exchange.getResponseBody().write(new byte[] {'x'});
                    exchange.close();
                });
        other.start();
        try {
            assertThat(
                            http.text(
                                    ROUTE,
                                    URI.create(
                                            "http://localhost:"
                                                    + other.getAddress().getPort()
                                                    + "/")))
                    .as("another host")
                    .isEqualTo("x");
        } finally {
            other.stop(0);
        }
    }

    @Test
    void aFileThatIsNotThereAfterAServerErrorIsStillNotThere() {
        URI uri = answering(Map.of(), 503, 404);

        assertThat(http().answerIfThere(ROUTE, uri)).isEmpty();
        assertThat(came).as("the requests").hasSize(2);
    }

    @Test
    void aRefusedConnectionIsTriedAgain() throws IOException {
        int closed;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closed = socket.getLocalPort();
        }
        List<Integer> tries = new ArrayList<>();
        HttpObserver observer =
                (route, host, port) -> {
                    tries.add(Http.BEFORE.isBound() ? Http.BEFORE.get().attempt() : 1);
                    return HttpObserver.NONE.begin(route, host, port);
                };

        assertThatThrownBy(
                        () ->
                                http(Duration.ofSeconds(5), LONG, observer)
                                        .text(ROUTE, URI.create("http://127.0.0.1:" + closed)))
                .message()
                .startsWith("ConnectException")
                .contains("; asked 4 times in ");
        assertThat(tries).as("each try is a request of its own").containsExactly(1, 2, 3, 4);
    }

    /** What a server does with each connection, and how often it may be asked. */
    @ParameterizedTest
    @CsvSource({
        "http, '', 4",
        "https, '', 4",
        "http, 'HTTP/1.1 200 OK\r\nContent-Length: 9\r\n\r\nx', 4",
        "http, 'no http\\r\\n\\r\\n', 1",
        "https, 'no tls', 1",
    })
    void onlyALostConnectionIsTriedAgain(String scheme, String answer, int expected)
            throws IOException {
        AtomicInteger asked = new AtomicInteger();
        HttpObserver observer =
                (route, host, port) -> {
                    asked.incrementAndGet();
                    return HttpObserver.NONE.begin(route, host, port);
                };
        try (ServerSocket raw = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> serve(raw, answer.translateEscapes()));

            Throwable failed =
                    catchThrowable(
                            () ->
                                    http(Duration.ofSeconds(5), LONG, observer)
                                            .text(
                                                    ROUTE,
                                                    URI.create(
                                                            scheme
                                                                    + "://127.0.0.1:"
                                                                    + raw.getLocalPort())));

            assertThat(failed).isInstanceOf(IOException.class);
            assertThat(asked.get()).as("tries, the last: %s", failed).isEqualTo(expected);
        }
    }

    private static void serve(ServerSocket raw, String answer) {
        while (!raw.isClosed()) {
            try (var client = raw.accept()) {
                client.getInputStream().read(new byte[4096]);
                client.getOutputStream().write(answer.getBytes(US_ASCII));
                client.getOutputStream().flush();
            } catch (IOException e) {
                // The next connection, or the end once the socket is closed.
            }
        }
    }

    @Test
    void anAnswerThatIsTooLargeIsNotAskedForAgain() {
        server.createContext(
                "/",
                exchange -> {
                    came.add(System.nanoTime());
                    exchange.sendResponseHeaders(200, VendorHttp.MOST_BYTES + 1);
                    exchange.getResponseBody().write(new byte[VendorHttp.MOST_BYTES + 1]);
                    exchange.close();
                });

        assertThatThrownBy(
                        () ->
                                http().text(
                                                ROUTE,
                                                URI.create(
                                                        "http://127.0.0.1:"
                                                                + server.getAddress().getPort())))
                .isInstanceOf(IOException.class);
        assertThat(came).as("the requests").hasSize(1);
    }

    @Test
    void aSilentVendorIsAskedOnce() throws IOException {
        AtomicInteger asked = new AtomicInteger();
        HttpObserver observer =
                (route, host, port) -> {
                    asked.incrementAndGet();
                    return HttpObserver.NONE.begin(route, host, port);
                };
        // Never accepted: the connection stands and nothing comes.
        try (ServerSocket raw = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            assertThatThrownBy(
                            () ->
                                    http(Duration.ofMillis(300), LONG, observer)
                                            .text(
                                                    ROUTE,
                                                    URI.create(
                                                            "http://127.0.0.1:"
                                                                    + raw.getLocalPort())))
                    .isInstanceOf(IOException.class);
        }
        assertThat(asked.get()).as("the requests").isEqualTo(1);
    }

    /** Harm prevented: Porelo stops waiting first and drops the tools already found. */
    @Test
    void aCallsRequestsEndBeforePoreloStopsWaiting() {
        LimitFactors limits = LimitFactors.parse("services=0.2");
        URI uri = answering(Map.of(), 200);
        long started = System.nanoTime();
        VendorHttp http =
                new VendorHttp(
                        "porelo-ecosystem-test",
                        Map.of(),
                        limits,
                        Set.of("http"),
                        HttpObserver.NONE);

        Throwable ended = null;
        while (ended == null) {
            ended =
                    catchThrowable(
                            () -> {
                                http.text(ROUTE, uri);
                                Thread.sleep(10);
                            });
        }

        assertThat(came).as("the requests answered before").isNotEmpty();
        assertThat(Duration.ofNanos(System.nanoTime() - started))
                .as("less than Porelo waits, by: %s", ended)
                .isLessThan(
                        limits.services(
                                Duration.ofSeconds(EcosystemProtocol.RESOLVE_CALL_SECONDS)));
    }

    /** Harm prevented: a person who doubles the pauses has the vendors asked eight times. */
    @ParameterizedTest
    @CsvSource({"retries=0.1, 1", "retries=1, 4", "retries=10, 4"})
    void aFactorNeverRaisesTheTries(String factors, int expected) {
        assertThat(VendorHttp.tries(LimitFactors.parse(factors))).isEqualTo(expected);
    }

    /** Harm prevented: a draft names the person's proxy or its password. */
    @Test
    void theTriesThroughAProxyNameNothingOfIt() {
        URI proxy = answering(Map.of("Content-Type", "text/plain"), 502);
        VendorHttp http =
                new VendorHttp(
                        "porelo-ecosystem-test",
                        Map.of("HTTP_PROXY", "http://here:s3cret@localhost:" + proxy.getPort()),
                        Duration.ofSeconds(5),
                        LONG,
                        4,
                        SOON,
                        Set.of("http"),
                        HttpObserver.NONE);

        // The proxy answers "here", which is also its user's name.
        assertThatThrownBy(() -> http.answer(ROUTE, URI.create("http://vendor.example/file")))
                .message()
                .matches("vendor\\.example answered 502; asked 4 times in \\d+ s");
        assertThat(came).as("the requests").hasSize(4);
    }
}
