package org.openkaryon.karyoforge.notebook.runtime;

import com.sun.net.httpserver.HttpServer;
import junit.framework.TestCase;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class NotebookServerProtocolTest extends TestCase {
    public void testBoundsAndOriginChecks() throws Exception {
        rejects(() -> connection("http://example.org/notebooks/", "secret"));
        rejects(() -> connection("https://example.org/notebooks/?token=secret", "secret"));
        rejects(() -> connection("https://example.org/notebooks/%2e%2e/", "secret"));
        rejects(() -> connection("https://example.org/notebooks/", "new\nline"));
        rejects(() -> JupyterJson.parse("{\"name\":1,\"name\":2}"));
        rejects(() -> JupyterJson.parse(new byte[]{(byte) 0xc3, (byte) 0x28}));
        rejects(() -> JupyterWebSocketCodec.decode(new byte[8]));
        try (var client = new JupyterServerClient(connection("https://example.org/notebooks/", "secret"))) {
            assertEquals("https://example.org/notebooks/api/kernels", client.endpoint("api/kernels").toString());
            rejects(() -> client.endpoint("https://example.org/elsewhere"));
            rejects(() -> client.endpoint("../other"));
            rejects(() -> client.endpoint("api/%2e%2e"));
            assertFalse(client.connection().toString().contains("secret"));
        }
    }

    public void testDiscoverySendsATokenHeaderHonorsBasePathAndDoesNotFollowRedirects() throws Exception {
        var auth = new AtomicReference<String>();
        var other = new java.util.concurrent.atomic.AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/lab/api/kernelspecs", exchange -> {
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = "{\"kernelspecs\":{\"bash\":{\"spec\":{\"display_name\":\"Bash\",\"language\":\"bash\"}}}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var stream = exchange.getResponseBody()) { stream.write(body); }
        });
        server.createContext("/lab/api/kernels", exchange -> {
            exchange.getResponseHeaders().add("Location", "/elsewhere");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/elsewhere", exchange -> { other.incrementAndGet(); exchange.sendResponseHeaders(204, -1); exchange.close(); });
        server.start();
        try (var client = new JupyterServerClient(connection("http://127.0.0.1:" + server.getAddress().getPort() + "/lab/", "fixture"))) {
            assertEquals(List.of(new NotebookKernelSpec("bash", "Bash", "bash")), client.kernelSpecs().get(5, TimeUnit.SECONDS));
            assertEquals("token fixture", auth.get());
            try {
                client.kernels().get(5, TimeUnit.SECONDS);
                fail("Redirects must not be followed");
            } catch (java.util.concurrent.ExecutionException expected) {
                assertTrue(expected.getCause().getMessage().contains("HTTP 302"));
            }
            assertEquals(0, other.get());
        } finally { server.stop(0); }
    }

    private static JupyterConnection connection(String url, String token) {
        return new JupyterConnection(url, token, null, "python3", "", "");
    }

    private static void rejects(Runnable operation) {
        try { operation.run(); fail("Invalid Jupyter input must be rejected"); }
        catch (IllegalArgumentException expected) { assertFalse(expected.getMessage().contains("secret")); }
    }
}
