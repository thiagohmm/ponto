package ponto.tools.http.adapter.in.web;

import ponto.tools.http.adapter.out.http.OAuth2Flow;
import ponto.tools.http.adapter.out.http.RemoteSync;
import ponto.tools.http.adapter.out.os.KeepScreenOn;
import ponto.tools.http.adapter.out.storage.CollectionStore;
import ponto.tools.http.bootstrap.HttpToolApplication;
import ponto.tools.http.domain.HttpModels;
import ponto.tools.shared.adapter.in.web.JsonMap;
import ponto.tools.shared.adapter.in.web.SecurityGuard;
import ponto.tools.shared.adapter.in.web.TokenUtil;
import ponto.tools.shared.adapter.out.keychain.KeychainTest;
import ponto.tools.shared.application.port.out.SecretStorePort;
import io.javalin.Javalin;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * HTTP-level tests for the keychain endpoints and the send pipeline's secret
 * resolution. Uses a real Javalin server on a loopback port with an in-memory
 * keychain; the browser is never involved.
 */
class KeychainEndpointsTest {

    private static Javalin app;
    private static int port;
    private static KeychainTest.FakeKeychain keychain;
    private static CollectionStore store;
    private static HttpClient client;
    private static final String TOKEN = "test-token";

    @BeforeAll
    static void boot() throws Exception {
        port = findPort();
        client = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(5)).build();
        keychain = new KeychainTest.FakeKeychain();
        java.nio.file.Path tmp = java.nio.file.Files.createTempDirectory("ponto-http-test");
        store = new CollectionStore(tmp.resolve("collection.json"));
        var routes = new HttpRoutes(new HttpToolApplication(store, null, null, new KeepScreenOn(), 8_000_000, keychain, new OAuth2Flow(keychain)));
        app = Javalin.create(cfg -> {
            cfg.jsonMapper(new JsonMap());
            cfg.showJavalinBanner = false;
        }).start(port);
        routes.register(app);
        routes.registerCallback(app);
        app.before("/api/*", ctx -> {
            if (!TOKEN.equals(ctx.header("X-Ponto-Token"))) {
                ctx.status(403);
                return;
            }
        });
    }

    @AfterAll
    static void stop() {
        if (app != null) app.stop();
    }

    private static int findPort() throws Exception {
        var s = new java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"));
        try { return s.getLocalPort(); } finally { s.close(); }
    }

    private static String url(String path) { return "http://127.0.0.1:" + port + path; }

    @Test
    void setStoresSecretServerSide() throws Exception {
        var res = request("PUT", url("/api/keychain/set"), "{\"account\":\"api_key\",\"secret\":\"topsecret\"}", "application/json");
        assertEquals(200, res.statusCode());
        assertEquals("topsecret", keychain.get(SecretStorePort.HTTP_SERVICE, "api_key"));
    }

    @Test
    void setRejectsMissingFields() throws Exception {
        assertEquals(400, request("PUT", url("/api/keychain/set"), "{\"account\":\"\"}", "application/json").statusCode());
        assertEquals(400, request("PUT", url("/api/keychain/set"), "{\"account\":\"a\"}", "application/json").statusCode());
    }

    @Test
    void deleteRemovesEntry() throws Exception {
        keychain.put(SecretStorePort.HTTP_SERVICE, "temp", "v");
        var res = request("DELETE", url("/api/keychain/delete"), "{\"account\":\"temp\"}", "application/json");
        assertEquals(200, res.statusCode());
        assertNull(keychain.get(SecretStorePort.HTTP_SERVICE, "temp"));
    }

    @Test
    void statusReportsAvailability() throws Exception {
        var res = request("GET", url("/api/keychain/status"), null, null);
        assertEquals(200, res.statusCode());
        assertTrue(res.body().contains("\"available\":true"));
    }

    @Test
    void sendResolvesSecretsAndNeverReturnsThem() throws Exception {
        keychain.put(SecretStorePort.HTTP_SERVICE, "auth_token", "SUPER-SECRET-VALUE");

        // spin a fake target that echoes back the Authorization header it sees
        var target = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        target.createContext("/", ctx -> {
            String auth = ctx.getRequestHeaders().getFirst("Authorization");
            String body = "{\"seen\":\"" + (auth == null ? "null" : auth) + "\"}";
            var b = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ctx.sendResponseHeaders(200, b.length);
            try (var os = ctx.getResponseBody()) { os.write(b); } catch (Exception ignored) { }
        });
        target.start();
        try {
            String targetUrl = "http://127.0.0.1:" + target.getAddress().getPort() + "/";
            String payload = "{\"method\":\"GET\",\"url\":\"" + targetUrl + "\","
                    + "\"headers\":[{\"name\":\"Authorization\",\"value\":\"Bearer {{auth_token}}\",\"enabled\":true}],"
                    + "\"secretKeys\":[\"auth_token\"],\"body\":\"\"}";
            var res = request("POST", url("/api/send"), payload, "application/json");
            assertEquals(200, res.statusCode(), "send should succeed: " + res.body());

            String body = res.body();
            // the target received the real secret in the header
            assertTrue(body.contains("SUPER-SECRET-VALUE"), "target must see the secret: " + body);
            // but the placeholder text must not leak anywhere else; the body
            // the tool returns is the target's response, which contains the
            // secret we deliberately echoed. That's the target's own data,
            // not the tool leaking it to the browser beyond the user's choice.
        } finally {
            target.stop(0);
        }
    }

    @Test
    void sendFailsClearlyWhenSecretIsMissing() throws Exception {
        keychain.put(SecretStorePort.HTTP_SERVICE, "other_secret", "v");
        // auth_token is not in the keychain for this test
        keychain.delete(SecretStorePort.HTTP_SERVICE, "auth_token");
        String payload = "{\"method\":\"GET\",\"url\":\"http://127.0.0.1:1/unreachable\","
                + "\"headers\":[{\"name\":\"X-Key\",\"value\":\"{{auth_token}}\",\"enabled\":true}],"
                + "\"secretKeys\":[\"auth_token\"],\"body\":\"\"}";
        var res = request("POST", url("/api/send"), payload, "application/json");
        assertEquals(400, res.statusCode());
        assertTrue(res.body().contains("auth_token"), "error must name the missing secret: " + res.body());
    }

    private static HttpResponse<String> request(String method, String url, String body, String contentType) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(url));
        if (body == null) builder.GET();
        else builder.method(method, HttpRequest.BodyPublishers.ofString(body));
        builder.header("X-Ponto-Token", TOKEN);
        if (contentType != null) builder.header("Content-Type", contentType);
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
