package ponto.tools.http.adapter.out.http;

import com.sun.net.httpserver.HttpServer;
import ponto.tools.shared.adapter.out.keychain.KeychainTest;
import ponto.tools.shared.application.port.out.SecretStorePort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class OAuth2FlowClientCredentialsTest {

    private HttpServer server;
    private String base;
    private final AtomicInteger tokenCalls = new AtomicInteger();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", exchange -> {
            tokenCalls.incrementAndGet();
            String body;
            try (java.io.InputStream is = exchange.getRequestBody()) {
                body = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
            String token = body.contains("grant_type=client_credentials")
                    ? "cc-token-" + tokenCalls.get()
                    : "unexpected-token";
            byte[] out = ("{\"access_token\":\"" + token + "\",\"token_type\":\"Bearer\",\"expires_in\":3600}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.createContext("/.well-known/openid-configuration", exchange -> {
            byte[] out = ("{\"issuer\":\"" + base + "\",\"authorization_endpoint\":\"" + base
                    + "/authorize\",\"token_endpoint\":\"" + base + "/token\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.stop(0);
    }

    @Test
    void clientCredentialsFetchesAndStoresToken() {
        KeychainTest.FakeKeychain keychain = new KeychainTest.FakeKeychain();
        OAuth2Flow flow = new OAuth2Flow(keychain);

        Map<String, Object> out = flow.clientCredentials(Map.of(
                "connectionId", "conn-cc",
                "tokenUrl", base + "/token",
                "clientId", "id-1",
                "clientSecret", "sec",
                "scopes", "read:all"));

        assertTrue((Boolean) out.get("ok"));
        assertEquals("cc-token-1",
                keychain.get(SecretStorePort.HTTP_SERVICE, "oauth:conn-cc:access_token"));
        assertEquals("client_credentials",
                keychain.get(SecretStorePort.HTTP_SERVICE, "oauth:conn-cc:grant_type"));
        assertEquals(base + "/token",
                keychain.get(SecretStorePort.HTTP_SERVICE, "oauth:conn-cc:token_url"));
    }

    @Test
    void refreshRepeatsClientCredentialsGrant() {
        KeychainTest.FakeKeychain keychain = new KeychainTest.FakeKeychain();
        OAuth2Flow flow = new OAuth2Flow(keychain);
        flow.clientCredentials(Map.of(
                "connectionId", "c2", "tokenUrl", base + "/token",
                "clientId", "id", "clientSecret", "s"));

        String refreshed = flow.refresh("c2");
        assertEquals("cc-token-2", refreshed, "refresh must re-run the CC grant, not use refresh_token");
        assertEquals(2, tokenCalls.get());
    }

    @Test
    void discoverFetchesOidcConfiguration() {
        OAuth2Flow flow = new OAuth2Flow(new KeychainTest.FakeKeychain());
        Map<String, Object> doc = flow.discover(base);
        assertEquals(base + "/.well-known/openid-configuration", doc.get("discoveryUrl"));
        assertEquals(base + "/token", doc.get("token_endpoint"));
        assertEquals(base + "/authorize", doc.get("authorization_endpoint"));
    }

    @Test
    void clientCredentialsValidatesInputs() {
        OAuth2Flow flow = new OAuth2Flow(new KeychainTest.FakeKeychain());
        assertThrows(IllegalArgumentException.class, () -> flow.clientCredentials(Map.of()));
        assertThrows(IllegalArgumentException.class, () -> flow.clientCredentials(Map.of(
                "connectionId", "ok id!", "tokenUrl", base + "/token", "clientId", "x")));
    }

    @Test
    void disconnectRemovesGrantKeys() {
        KeychainTest.FakeKeychain keychain = new KeychainTest.FakeKeychain();
        OAuth2Flow flow = new OAuth2Flow(keychain);
        flow.clientCredentials(Map.of(
                "connectionId", "c3", "tokenUrl", base + "/token",
                "clientId", "id", "clientSecret", "s"));
        flow.disconnect("c3");
        assertNull(keychain.get(SecretStorePort.HTTP_SERVICE, "oauth:c3:access_token"));
        assertNull(keychain.get(SecretStorePort.HTTP_SERVICE, "oauth:c3:grant_type"));
    }
}