package org.fuin.porelo.ecosystem.flutter;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.fuin.porelo.contracts.http.ClientCall;
import org.fuin.porelo.contracts.http.TraceContext;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.InstalledEcosystem;
import org.fuin.porelo.wire.LimitFactors;

/** A resolve of an adapter's process that is ended right after its answer, and what it sent. */
final class TracedResolve {
    private static final String TRACE = "0af7651916cd43dd8448eb211c80319c";
    private static final String CALLER = "b7ad6b7169203331";
    private static final int SERVER = 2;
    private static final int CLIENT = 3;

    private TracedResolve() {}

    /** One span as OTLP writes it: ids in hex, the rest as its bytes. */
    private record Sent(String trace, String id, String parent, long kind, String all) {}

    static void isPartOfTheCallersTrace(Path executable, Path root, Fixture f) throws IOException {
        List<Finding> detected = new FlutterEcosystem().detect(f.checkout, f.home).findings();
        List<byte[]> bodies = new CopyOnWriteArrayList<>();
        HttpServer collector = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        collector.createContext(
                "/",
                exchange -> {
                    byte[] body = exchange.getRequestBody().readAllBytes();
                    if (exchange.getRequestURI().getPath().equals("/v1/traces")) {
                        bodies.add(body);
                    }
                    exchange.getResponseHeaders().add("Content-Type", "application/x-protobuf");
                    exchange.sendResponseHeaders(200, -1);
                    exchange.close();
                });
        collector.start();
        int proxy = closedPort();
        try {
            try (InstalledEcosystem adapter =
                    InstalledEcosystem.forResolve(
                            executable,
                            root,
                            Map.of("HTTPS_PROXY", "http://planted-user:planted@127.0.0.1:" + proxy),
                            LimitFactors.DEFAULT,
                            Map.of(
                                    "OTEL_EXPORTER_OTLP_ENDPOINT",
                                    "http://127.0.0.1:" + collector.getAddress().getPort()),
                            operation -> caller())) {
                adapter.resolve(f.checkout, f.home, detected, List.of());
            }

            List<Sent> spans = new ArrayList<>();
            for (byte[] body : bodies) {
                spans.addAll(spans(body));
            }
            List<Sent> served =
                    spans.stream()
                            .filter(
                                    s ->
                                            s.kind() == SERVER
                                                    && s.all().contains("Ecosystem/Resolve"))
                            .toList();
            assertThat(served)
                    .as("the call as the caller's child, among %s", spans)
                    .singleElement()
                    .satisfies(s -> assertThat(s.trace()).isEqualTo(TRACE))
                    .satisfies(s -> assertThat(s.parent()).isEqualTo(CALLER));
            assertThat(spans.stream().filter(s -> s.kind() == CLIENT))
                    .as("each request to a vendor as the call's child")
                    .isNotEmpty()
                    .allSatisfy(s -> assertThat(s.trace()).isEqualTo(TRACE))
                    .allSatisfy(s -> assertThat(s.parent()).isEqualTo(served.get(0).id()))
                    .anySatisfy(
                            s ->
                                    assertThat(s.all())
                                            .contains(
                                                    "storage.googleapis.com",
                                                    "/flutter_infra_release/releases/releases_linux.json"));
            assertThat(bodies)
                    .as("nothing of the request, the proxy or the checkout")
                    .allSatisfy(
                            body ->
                                    assertThat(new String(body, StandardCharsets.ISO_8859_1))
                                            .contains("porelo-ecosystem-flutter")
                                            .doesNotContain(
                                                    "planted",
                                                    ":" + proxy,
                                                    "pub.example.org",
                                                    "3.4.0",
                                                    f.checkout.toString()));
        } finally {
            collector.stop(0);
        }
    }

    private static ClientCall caller() {
        return new ClientCall() {
            @Override
            public TraceContext trace() {
                return new TraceContext("00-" + TRACE + "-" + CALLER + "-01", null);
            }

            @Override
            public void ended(String outcome) {
                // The caller's own span is not what is asked here.
            }
        };
    }

    // Refused at once: no vendor is asked, and no test waits for one.
    private static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    // ExportTraceServiceRequest.resource_spans, ResourceSpans.scope_spans, ScopeSpans.spans.
    private static List<Sent> spans(byte[] request) {
        List<Sent> found = new ArrayList<>();
        for (byte[] resource : parts(request, 1)) {
            for (byte[] scope : parts(resource, 2)) {
                for (byte[] span : parts(scope, 2)) {
                    found.add(
                            new Sent(
                                    hex(parts(span, 1)),
                                    hex(parts(span, 2)),
                                    hex(parts(span, 4)),
                                    ByteBuffer.wrap(parts(span, 6).get(0)).getLong(),
                                    new String(span, StandardCharsets.ISO_8859_1)));
                }
            }
        }
        return found;
    }

    private static String hex(List<byte[]> value) {
        return value.isEmpty() ? "" : HexFormat.of().formatHex(value.get(0));
    }

    /** The values of one field of a protobuf message; a number as its eight bytes. */
    private static List<byte[]> parts(byte[] message, int field) {
        List<byte[]> found = new ArrayList<>();
        ByteBuffer in = ByteBuffer.wrap(message);
        while (in.hasRemaining()) {
            long tag = varint(in);
            byte[] value =
                    switch ((int) (tag & 7)) {
                        case 0 -> ByteBuffer.allocate(8).putLong(varint(in)).array();
                        case 1 -> new byte[8];
                        case 2 -> new byte[(int) varint(in)];
                        case 5 -> new byte[4];
                        default -> throw new IllegalStateException("no protobuf: tag " + tag);
                    };
            if ((tag & 7) != 0) {
                in.get(value);
            }
            if (tag >>> 3 == field) {
                found.add(value);
            }
        }
        return found;
    }

    private static long varint(ByteBuffer in) {
        long value = 0;
        for (int shift = 0; ; shift += 7) {
            byte next = in.get();
            value |= (long) (next & 0x7f) << shift;
            if (next >= 0) {
                return value;
            }
        }
    }
}
