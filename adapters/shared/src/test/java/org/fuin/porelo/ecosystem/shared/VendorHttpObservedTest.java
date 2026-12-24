package org.fuin.porelo.ecosystem.shared;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpHeaders;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.fuin.porelo.forge.http.Before;
import org.fuin.porelo.forge.http.HttpObserver;
import org.fuin.porelo.forge.http.Observed;
import org.fuin.porelo.forge.http.Route;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Harm prevented: what a project asks, or the person's proxy, leaves in a trace, or a request that
 * failed is told as one that did not.
 */
@Timeout(30)
class VendorHttpObservedTest {
    private static final Route ROUTE = new Route("vendor", "GET", "/{group}/{version}/{file}");
    private static final Set<String> PLAIN = Set.of("http", "https");
    private static final Duration LONG = Duration.ofSeconds(20);
    private static final String ASKED = "/planted-group/planted-version/planted-file?planted=query";

    private final List<String> told = new ArrayList<>();
    private Map<String, String> given = Map.of();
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

    private final HttpObserver observer =
            (route, host, port) -> {
                told.add("begin " + route + " " + host + " " + port);
                return new Observed() {
                    @Override
                    public Map<String, String> headers() {
                        return given;
                    }

                    @Override
                    public void before(Before before) {
                        told.add("before " + before);
                    }

                    @Override
                    public void sent(long bytes) {
                        told.add("sent " + bytes);
                    }

                    @Override
                    public void answered(int status, HttpHeaders headers) {
                        told.add("answered " + status + " " + headers.map());
                    }

                    @Override
                    public void ended(long bytes) {
                        told.add("ended " + bytes);
                    }

                    @Override
                    public void failed(String errorType) {
                        told.add("failed " + errorType);
                    }

                    @Override
                    public void detail(String key, String value) {
                        told.add("detail " + key + " " + value);
                    }

                    @Override
                    public void detail(String key, long value) {
                        told.add("detail " + key + " " + value);
                    }

                    @Override
                    public void close() {
                        told.add("close");
                    }
                };
            };

    private VendorHttp http(Map<String, String> proxies, Duration perRequest) {
        return new VendorHttp("porelo-ecosystem-test", proxies, perRequest, LONG, PLAIN, observer);
    }

    private String begin(int port) {
        return "begin " + ROUTE + " 127.0.0.1 " + port;
    }

    private URI asked(int port) {
        return URI.create("http://127.0.0.1:" + port + ASKED);
    }

    private int answers(int status, byte[] body) {
        server.createContext(
                "/",
                exchange -> {
                    exchange.getResponseHeaders().add("X-Vendor", "planted-header");
                    exchange.sendResponseHeaders(status, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
        return server.getAddress().getPort();
    }

    @Test
    void anAnswerIsToldByItsRouteHostStatusAndSizeAlone() throws IOException {
        int port = answers(200, "here".getBytes(US_ASCII));

        assertThat(http(Map.of(), LONG).text(ROUTE, asked(port))).isEqualTo("here");

        assertThat(told)
                .as("one request, in the order Observed names")
                .containsExactly(begin(port), "answered 200 {}", "sent 0", "ended 4", "close");
        assertThat(told.toString()).as("nothing of this one request").doesNotContain("planted");
    }

    @Test
    void theProxyAndItsUserAreNotTold() throws IOException {
        int port = answers(200, "here".getBytes(US_ASCII));
        Map<String, String> proxies =
                Map.of("HTTPS_PROXY", "http://planted-user:planted-secret@localhost:" + port);

        assertThat(
                        http(proxies, LONG)
                                .text(ROUTE, URI.create("http://vendor.example:8123" + ASKED)))
                .as("the proxy answered")
                .isEqualTo("here");

        assertThat(told.get(0)).as("the vendor asked").endsWith(" vendor.example 8123");
        assertThat(told.toString())
                .as("neither the proxy nor what it was given")
                .doesNotContain("planted", "localhost", String.valueOf(port));
    }

    @Test
    void anotherStatusIsAnAnswerAndNoFailure() {
        int port = answers(404, "none".getBytes(US_ASCII));

        assertThatThrownBy(() -> http(Map.of(), LONG).text(ROUTE, asked(port)))
                .hasMessage("127.0.0.1 answered 404");

        assertThat(told)
                .containsExactly(begin(port), "answered 404 {}", "sent 0", "ended 4", "close");
    }

    @Test
    void aBodyThatStopsIsToldWithWhatCameAndTheTimeUp() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        try (ServerSocket raw = raw(done)) {
            assertThatThrownBy(
                            () ->
                                    http(Map.of(), Duration.ofSeconds(2))
                                            .text(ROUTE, asked(raw.getLocalPort())))
                    .hasMessage("no answer in time");

            assertThat(told)
                    .containsExactly(
                            begin(raw.getLocalPort()),
                            "answered 200 {}",
                            "sent 0",
                            "ended 1",
                            "failed TimeoutException",
                            "close");
        } finally {
            done.countDown();
        }
    }

    @Test
    void aBodyThatBreaksIsToldWithWhatCame() throws Exception {
        CountDownLatch done = new CountDownLatch(0);
        try (ServerSocket raw = raw(done)) {
            assertThatThrownBy(() -> http(Map.of(), LONG).text(ROUTE, asked(raw.getLocalPort())))
                    .hasMessageStartingWith("IOException");

            assertThat(told)
                    .containsExactly(
                            begin(raw.getLocalPort()),
                            "answered 200 {}",
                            "sent 0",
                            "ended 1",
                            "failed IOException",
                            "close");
        }
    }

    // Answers one byte of nine, then holds the connection until told to end it.
    private static ServerSocket raw(CountDownLatch done) throws IOException {
        ServerSocket raw = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        Thread.ofVirtual()
                .start(
                        () -> {
                            try (Socket client = raw.accept()) {
                                client.getInputStream().read(new byte[4096]);
                                client.getOutputStream()
                                        .write(
                                                "HTTP/1.1 200 OK\r\nContent-Length: 9\r\n\r\nx"
                                                        .getBytes(US_ASCII));
                                client.getOutputStream().flush();
                                done.await();
                            } catch (IOException | InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        });
        return raw;
    }

    @Test
    void aBodyOverTheCapIsAFailure() {
        int port = answers(200, new byte[VendorHttp.MOST_BYTES + 1]);

        assertThatThrownBy(() -> http(Map.of(), LONG).text(ROUTE, asked(port)))
                .hasMessageStartingWith("IOException");

        assertThat(told).as("one end and one close").hasSize(6);
        assertThat(told.get(1)).as("the status it began with").isEqualTo("answered 200 {}");
        assertThat(told.subList(4, 6)).containsExactly("failed IOException", "close");
    }

    @Test
    void anInterruptedReadIsAFailure() {
        int port = answers(200, "here".getBytes(US_ASCII));
        VendorHttp http = http(Map.of(), LONG);

        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> http.text(ROUTE, asked(port))).hasMessage("interrupted");
        } finally {
            assertThat(Thread.interrupted()).as("the caller still sees it").isTrue();
        }

        assertThat(told.get(0)).isEqualTo(begin(port));
        assertThat(told.subList(told.size() - 2, told.size()))
                .containsExactly("failed InterruptedException", "close");
    }

    @Test
    void aRequestTheClientRefusesIsAFailureToo() {
        int port = answers(200, "here".getBytes(US_ASCII));
        given = Map.of("traceparent", "no\nvalue");

        assertThatThrownBy(() -> http(Map.of(), LONG).text(ROUTE, asked(port)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(told)
                .containsExactly(begin(port), "sent 0", "failed IllegalArgumentException", "close");
    }

    @Test
    void anAddressThatIsNotAskedIsNoRequest() {
        assertThatThrownBy(
                        () -> http(Map.of(), LONG).text(ROUTE, URI.create("ftp://vendor.example/")))
                .isInstanceOf(IOException.class);

        assertThat(told).as("nothing was sent").isEmpty();
    }

    @Test
    void aCallWhoseTimeIsUpIsNoRequest() {
        int port = answers(200, "here".getBytes(US_ASCII));
        VendorHttp http =
                new VendorHttp(
                        "porelo-ecosystem-test", Map.of(), LONG, Duration.ZERO, PLAIN, observer);

        assertThatThrownBy(() -> http.text(ROUTE, asked(port))).hasMessage("the call's time is up");

        assertThat(told).as("nothing was sent").isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "https://vendor.example/x, 443",
        "HTTPS://vendor.example/x, 443",
        "http://vendor.example/x, 80",
        "https://vendor.example:8443/x, 8443"
    })
    void aPortNotWrittenIsItsSchemes(String address, int port) {
        assertThat(VendorHttp.port(URI.create(address))).isEqualTo(port);
    }

    @ParameterizedTest
    @CsvSource({
        "https://[2001:db8::1]:8443/x, 2001:db8::1",
        "https://vendor.example/x, vendor.example"
    })
    void anIpv6HostIsToldWithoutItsBrackets(String address, String host) {
        assertThat(VendorHttp.host(URI.create(address))).isEqualTo(host);
    }

    @Test
    void anObserverChangesNoHeaderButTheTrace() throws IOException {
        AtomicReference<String> agent = new AtomicReference<>();
        server.createContext(
                "/",
                exchange -> {
                    agent.set(exchange.getRequestHeaders().getFirst("User-Agent"));
                    exchange.sendResponseHeaders(200, -1);
                    exchange.close();
                });
        given = Map.of("User-Agent", "another");

        http(Map.of(), LONG).text(ROUTE, asked(server.getAddress().getPort()));

        assertThat(agent.get()).as("who asks").isEqualTo("porelo-ecosystem-test");
    }

    @Test
    void theTraceGivenIsSentAndNoneWithoutAnObserver() throws IOException {
        AtomicReference<String> trace = new AtomicReference<>();
        server.createContext(
                "/",
                exchange -> {
                    trace.set(exchange.getRequestHeaders().getFirst("traceparent"));
                    exchange.sendResponseHeaders(200, -1);
                    exchange.close();
                });
        int port = server.getAddress().getPort();
        String parent = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
        given = Map.of("traceparent", parent);

        http(Map.of(), LONG).text(ROUTE, asked(port));
        assertThat(trace.get()).as("the observer's trace").isEqualTo(parent);

        new VendorHttp("porelo-ecosystem-test", Map.of(), LONG, LONG, PLAIN, HttpObserver.NONE)
                .text(ROUTE, asked(port));
        assertThat(trace.get()).as("no header of its own").isNull();
    }
}
