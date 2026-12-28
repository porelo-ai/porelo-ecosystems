package org.fuin.porelo.ecosystem.shared;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpHeaders;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.fuin.porelo.forge.http.HttpObserver;
import org.fuin.porelo.forge.http.Route;
import org.fuin.porelo.wire.LimitFactors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Harm prevented: a draft without its tool does not say what the vendor said, or repeats a proxy's
 * password.
 */
class VendorRefusalTest {
    private static final Route ROUTE = new Route("vendor", "GET", "/{file}");
    private static final Instant NOW = Instant.parse("2026-01-02T03:04:05Z");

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

    private URI answering(int status, Map<String, String> headers, String body) {
        server.createContext(
                "/",
                exchange -> {
                    headers.forEach(exchange.getResponseHeaders()::add);
                    byte[] bytes = body.getBytes(UTF_8);
                    exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
                    exchange.getResponseBody().write(bytes);
                    exchange.close();
                });
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/file");
    }

    private static ToolUnavailable refused(Map<String, String> proxies, URI uri) {
        try (VendorHttp http =
                new VendorHttp(
                        "porelo-ecosystem-test",
                        proxies,
                        // One try: what is tried again is VendorRetryTest's.
                        LimitFactors.parse("retries=0.1"),
                        Set.of("http", "https"),
                        HttpObserver.NONE)) {
            return catchThrowableOfType(ToolUnavailable.class, () -> http.answer(ROUTE, uri));
        }
    }

    @Test
    void aVendorsRefusalReachesTheToolWithItsOwnWords() {
        URI uri =
                answering(
                        403,
                        Map.of("Content-Type", "application/json", "Retry-After", "30"),
                        """
                        {"message":"API rate limit exceeded","documentation_url":"https://x.example"}
                        """);

        ToolUnavailable refused = refused(Map.of(), uri);

        assertThat(refused)
                .as("host, status, message and wait")
                .hasMessage("127.0.0.1 answered 403: API rate limit exceeded; asked to wait 30 s");
        assertThat(refused.getCause()).as("what failed").isInstanceOf(IOException.class);
    }

    @Test
    void aPageOfHtmlGivesItsStatusAlone() {
        URI uri =
                answering(
                        404,
                        Map.of("Content-Type", "text/html"),
                        "<html><h1>Not found</h1></html>");

        assertThat(refused(Map.of(), uri)).hasMessage("127.0.0.1 answered 404");
    }

    @Test
    void anEmptyRefusalGivesItsStatusAlone() {
        assertThat(refused(Map.of(), answering(429, Map.of(), "")))
                .hasMessage("127.0.0.1 answered 429");
    }

    @Test
    void aLongTextOfControlCharactersIsCutToOneLine() {
        String body = "bad\u001b[31m\u2028thing\u202e " + "x".repeat(10_000);

        assertThat(refused(Map.of(), answering(500, Map.of("Content-Type", "text/plain"), body)))
                .message()
                .as("a draft is read by a person")
                .startsWith("127.0.0.1 answered 500: bad [31m thing xxx")
                .hasSizeLessThan(300)
                .doesNotContainPattern("[\\p{Cntrl}\\u2028\\u202e]");
    }

    @Test
    void aProxyThatRefusesTheConnectionIsNotNamed() throws IOException {
        int closed;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closed = socket.getLocalPort();
        }

        ToolUnavailable refused =
                refused(
                        Map.of("HTTP_PROXY", "http://user:s3cret@localhost:" + closed),
                        URI.create("http://vendor.example/file"));

        assertThat(refused)
                .message()
                .as("who was asked and the kind of failure")
                .startsWith("vendor.example did not answer: ConnectException")
                .doesNotContain("localhost")
                .doesNotContain("user")
                .doesNotContain("s3cret");
        assertThat(refused.getCause()).as("what failed").isInstanceOf(IOException.class);
    }

    @ParameterizedTest
    @CsvSource({"blocked by localhost", "user is not allowed", "bad password p@ss", "S3CRET"})
    void aRefusalThatNamesTheProxyGivesItsStatusAlone(String said) {
        answering(502, Map.of("Content-Type", "text/plain"), said);

        ToolUnavailable refused =
                refused(
                        Map.of(
                                "HTTPS_PROXY",
                                "http://user:p%40ss@localhost:" + server.getAddress().getPort(),
                                "http_proxy",
                                "http://other:s3cret@elsewhere.example"),
                        URI.create("http://vendor.example/file"));

        assertThat(refused).as("a proxy wrote it").hasMessage("vendor.example answered 502");
    }

    @Test
    void aShortPasswordDoesNotHideWhatAVendorSaid() {
        answering(403, Map.of("Content-Type", "text/plain"), "rate limit exceeded");

        assertThat(
                        refused(
                                Map.of(
                                        "HTTP_PROXY",
                                        "http://e:x@localhost:" + server.getAddress().getPort()),
                                URI.create("http://vendor.example/file")))
                .as("'x' stands in 'exceeded', and is not said by it")
                .hasMessage("vendor.example answered 403: rate limit exceeded");
    }

    @ParameterizedTest
    @CsvSource({
        "Retry-After, 120, 120",
        "Retry-After, 'Fri, 02 Jan 2026 03:05:05 GMT', 60",
        "Retry-After, 'Fri, 02 Jan 2026 03:03:05 GMT', ",
        "Retry-After, soon, ",
        "Retry-After, 99999999999999999999, ",
        "x-ratelimit-reset, 1767323345, 300"
    })
    void theWaitAVendorAsksIsKept(String header, String value, Long seconds) {
        HttpHeaders headers =
                HttpHeaders.of(
                        Map.of(header, List.of(value), "x-ratelimit-remaining", List.of("0")),
                        (name, one) -> true);

        assertThat(
                        VendorRefused.of("h", 429, headers, new byte[0], NOW, text -> false)
                                .asksToWait())
                .as("%s: %s", header, value)
                .isEqualTo(java.util.Optional.ofNullable(seconds).map(Duration::ofSeconds));
    }

    @Test
    void aLimitWithRequestsLeftAsksForNoWait() {
        HttpHeaders headers =
                HttpHeaders.of(
                        Map.of(
                                "x-ratelimit-reset",
                                List.of("1767323345"),
                                "x-ratelimit-remaining",
                                List.of("12")),
                        (name, one) -> true);

        assertThat(
                        VendorRefused.of("h", 404, headers, new byte[0], NOW, text -> false)
                                .asksToWait())
                .as("the reset stands in every answer of GitHub's")
                .isEmpty();
    }
}
