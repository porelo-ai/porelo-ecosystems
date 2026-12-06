package org.fuin.porelo.ecosystem.shared;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import org.fuin.porelo.wire.LimitFactors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Harm prevented: a lookup hangs a first start, ignores the proxy, or says its credential. */
class VendorHttpTest {
    private static final Duration SHORT = Duration.ofMillis(300);

    @ParameterizedTest
    @CsvSource({
        "HTTPS_PROXY, http://proxy.example:3128, proxy.example, 3128",
        "https_proxy, proxy.example:3128, proxy.example, 3128",
        "HTTP_PROXY, http://proxy.example, proxy.example, 80",
        "HTTPS_PROXY, http://user:secret@proxy.example:3128, proxy.example, 3128"
    })
    void theProxyIsItsAddressAlone(String name, String written, String host, int port) {
        var address = VendorHttp.proxy(Map.of(name, written)).orElseThrow();

        assertThat(address.getHostString()).as("no credential in it").isEqualTo(host);
        assertThat(address.getPort()).as("its port").isEqualTo(port);
    }

    @Test
    void aProxyThatCannotBeReadSaysNothingOfIt() {
        assertThatThrownBy(() -> VendorHttp.proxy(Map.of("HTTPS_PROXY", "http://u:s#cret@p:1 x")))
                .as("a password can stand in it")
                .isInstanceOf(ToolUnavailable.class)
                .hasMessageNotContaining("cret")
                .hasNoCause();
    }

    /** Harm prevented: the person's proxy is passed by, or the lookup ends in a crash. */
    @ParameterizedTest
    @CsvSource({
        "http://u:p@ss@proxy.example.org:3128",
        "http://corp_proxy.example.org:3128",
        "http://proxy.example.org:abc",
        "http://:3128",
        "http://proxy.example.org:99999"
    })
    void aProxyWithNoHostOrPortToTakeIsRefusedNotPassedBy(String written) {
        assertThatThrownBy(() -> VendorHttp.proxy(Map.of("HTTPS_PROXY", written)))
                .as("never a direct connection in its place")
                .isInstanceOf(ToolUnavailable.class)
                .hasMessage("HTTPS_PROXY could not be read");
    }

    @ParameterizedTest
    @CsvSource({
        "*, api.github.com, true",
        "'api.github.com,example.org', api.github.com, true",
        ".github.com, api.github.com, true",
        "github.com, api.github.com, true",
        "hub.com, api.github.com, false",
        "example.org, api.github.com, false"
    })
    void noProxyGoesDirectToWhatItNames(String noProxy, String host, boolean direct) {
        var chosen =
                VendorHttp.selector(
                                Map.of(
                                        "HTTPS_PROXY",
                                        "http://proxy.example:3128",
                                        "NO_PROXY",
                                        noProxy))
                        .select(URI.create("https://" + host + "/"));

        assertThat(chosen.get(0).equals(Proxy.NO_PROXY)).as(host).isEqualTo(direct);
    }

    @Test
    @Timeout(10)
    void aBodyThatStopsCostsOneRequestsTime() throws IOException {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual()
                    .start(
                            () -> {
                                try (Socket client = server.accept()) {
                                    client.getOutputStream()
                                            .write(
                                                    "HTTP/1.1 200 OK\r\nContent-Length: 9\r\n\r\nx"
                                                            .getBytes(US_ASCII));
                                    client.getOutputStream().flush();
                                    Thread.sleep(Duration.ofSeconds(30));
                                } catch (IOException | InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                }
                            });
            VendorHttp http =
                    new VendorHttp("porelo-ecosystem-test", Map.of(), SHORT, Duration.ofSeconds(5));
            URI uri = URI.create("http://127.0.0.1:" + server.getLocalPort() + "/");

            assertThatThrownBy(() -> http.text(uri))
                    .as("headers alone do not end the wait")
                    .isInstanceOf(IOException.class);
        }
    }

    @Test
    void aRedirectIsFollowed() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/from",
                exchange -> {
                    exchange.getResponseHeaders().add("Location", "/to");
                    exchange.sendResponseHeaders(302, -1);
                    exchange.close();
                });
        server.createContext(
                "/to",
                exchange -> {
                    byte[] body = "here".getBytes(US_ASCII);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
        server.start();
        try {
            URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/from");

            assertThat(
                            new VendorHttp("porelo-ecosystem-test", Map.of(), LimitFactors.DEFAULT)
                                    .text(uri))
                    .as("any server may answer with one")
                    .isEqualTo("here");
        } finally {
            server.stop(0);
        }
    }

    /** Harm prevented: a slow network is met by a new build rather than by one setting. */
    @Test
    void theServicesFactorScalesTheRequestsLimit() throws IOException {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread silent =
                    Thread.ofVirtual()
                            .start(
                                    () -> {
                                        try (Socket client = server.accept()) {
                                            Thread.sleep(Duration.ofSeconds(30));
                                        } catch (IOException | InterruptedException e) {
                                            Thread.currentThread().interrupt();
                                        }
                                    });
            try {
                VendorHttp http =
                        new VendorHttp(
                                "porelo-ecosystem-test",
                                Map.of(),
                                LimitFactors.parse("services=0.1"));
                URI uri = URI.create("http://127.0.0.1:" + server.getLocalPort() + "/");
                long started = System.nanoTime();

                assertThatThrownBy(() -> http.text(uri)).isInstanceOf(IOException.class);
                assertThat(Duration.ofNanos(System.nanoTime() - started))
                        .as("a tenth of the 5 s a request may take, not all of them")
                        .isLessThan(Duration.ofSeconds(3));
            } finally {
                silent.interrupt();
            }
        }
    }

    @Test
    void theServicesFactorScalesTheCallsLimit() throws IOException {
        java.util.concurrent.atomic.AtomicBoolean first =
                new java.util.concurrent.atomic.AtomicBoolean(true);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    try {
                        // The first answer is slower than a request's scaled limit, as one
                        // request on a loaded machine may be.
                        Thread.sleep(Duration.ofMillis(first.getAndSet(false) ? 700 : 50));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    exchange.sendResponseHeaders(200, 1);
                    exchange.getResponseBody().write(new byte[] {'x'});
                    exchange.close();
                });
        server.start();
        try {
            // The call's time runs from when it is made.
            long started = System.nanoTime();
            VendorHttp http =
                    new VendorHttp(
                            "porelo-ecosystem-test", Map.of(), LimitFactors.parse("services=0.1"));
            URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
            java.util.concurrent.atomic.AtomicInteger answered =
                    new java.util.concurrent.atomic.AtomicInteger();

            // A request may run past its own scaled limit; only the call's end stops the loop.
            // Bounded, so a call that never ends fails the test instead of hanging it.
            String ended = "";
            while (System.nanoTime() - started < Duration.ofSeconds(6).toNanos()) {
                try {
                    http.text(uri);
                    answered.incrementAndGet();
                } catch (IOException e) {
                    if ("the call's time is up".equals(e.getMessage())) {
                        ended = e.getMessage();
                        break;
                    }
                }
            }
            Duration took = Duration.ofNanos(System.nanoTime() - started);

            assertThat(ended)
                    .as("the call's own limit ended it")
                    .isEqualTo("the call's time is up");
            assertThat(answered.get())
                    .as("the requests after the slow one were answered")
                    .isPositive();
            assertThat(took)
                    .as("a tenth of the 20 s a call's requests share, not all of them")
                    .isGreaterThanOrEqualTo(Duration.ofSeconds(2))
                    .isLessThan(Duration.ofSeconds(6));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aCallsTimeIsSharedByItsRequests() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    exchange.sendResponseHeaders(200, 0);
                    exchange.getResponseBody().write(new byte[] {'x'});
                    exchange.close();
                });
        server.start();
        try {
            VendorHttp http =
                    new VendorHttp("porelo-ecosystem-test", Map.of(), SHORT, Duration.ZERO);
            URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");

            assertThatThrownBy(() -> http.text(uri))
                    .as("no request starts past the call's limit")
                    .isInstanceOf(IOException.class);
        } finally {
            server.stop(0);
        }
    }
}
