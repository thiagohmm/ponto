package ponto.tools.http.adapter.out.http;

import ponto.tools.shared.adapter.out.keychain.KeychainTest;
import ponto.tools.shared.application.port.out.SecretStorePort;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OAuth2FlowTest {

    // —— PKCE ——

    @Test
    void verifierIsLongAndUrlSafe() {
        String v = OAuth2Flow.generateVerifier();
        assertTrue(v.length() >= 40, "verifier must be high entropy");
        assertTrue(v.matches("[A-Za-z0-9_-]+"), "verifier must be URL-safe base64");
    }

    @Test
    void challengeIsS256Sha256OfVerifier() throws Exception {
        String verifier = OAuth2Flow.generateVerifier();
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(verifier.getBytes(StandardCharsets.US_ASCII));
        String expected = Base64.getUrlEncoder().withoutPadding().encodeToString(md.digest());
        assertEquals(expected, OAuth2Flow.challengeFrom(verifier));
    }

    @Test
    void challengeIsDifferentFromVerifier() {
        String v = OAuth2Flow.generateVerifier();
        assertNotEquals(v, OAuth2Flow.challengeFrom(v));
    }

    @Test
    void stateIsUniquePerCall() {
        assertNotEquals(OAuth2Flow.generateState(), OAuth2Flow.generateState());
    }

    // —— JWT decode ——

    private static String makeJwt(Map<String, Object> header, Map<String, Object> payload) {
        String h = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String p = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payloadJson(payload).getBytes(StandardCharsets.UTF_8));
        String sig = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("sig".getBytes(StandardCharsets.UTF_8));
        return h + "." + p + "." + sig;
    }

    private static String payloadJson(Map<String, Object> payload) {
        StringBuilder b = new StringBuilder("{");
        payload.forEach((k, v) -> {
            if (b.length() > 1) b.append(',');
            b.append("\"").append(k).append("\":");
            if (v instanceof String s) b.append("\"").append(s).append("\"");
            else b.append(String.valueOf(v));
        });
        return b.append('}').toString();
    }

    @Test
    void decodesHeaderAndPayload() {
        String jwt = makeJwt(Map.of(), Map.of("sub", "user-123", "iss", "https://auth.example.com"));
        Map<String, Object> header = OAuth2Flow.decodeJwtHeader(jwt);
        Map<String, Object> payload = OAuth2Flow.decodeJwtPayload(jwt);
        assertNotNull(header);
        assertEquals("HS256", header.get("alg"));
        assertNotNull(payload);
        assertEquals("user-123", payload.get("sub"));
        assertEquals("https://auth.example.com", payload.get("iss"));
    }

    @Test
    void returnsNullForMalformedJwt() {
        assertNull(OAuth2Flow.decodeJwtPayload("not-a-jwt"));
        assertNull(OAuth2Flow.decodeJwtPayload(null));
        assertNull(OAuth2Flow.decodeJwtHeader(""));
    }

    @Test
    void isJwtUsableRespectsExpiry() {
        long future = (System.currentTimeMillis() / 1000L) + 3600;
        long past = (System.currentTimeMillis() / 1000L) - 3600;
        assertTrue(OAuth2Flow.isJwtUsable(makeJwt(Map.of(), Map.of("exp", future))));
        assertFalse(OAuth2Flow.isJwtUsable(makeJwt(Map.of(), Map.of("exp", past))));
        assertTrue(OAuth2Flow.isJwtUsable(makeJwt(Map.of(), Map.of("sub", "u")))); // no exp → usable
    }

    // —— Flow against a fake token endpoint ——

    @Test
    void startBuildsAuthorizeUrlWithPkceAndState() {
        OAuth2Flow flow = new OAuth2Flow(new KeychainTest.FakeKeychain());
        String url = flow.start(Map.of(
                "connectionId", "test-conn",
                "authUrl", "https://auth.example.com/authorize",
                "tokenUrl", "https://auth.example.com/token",
                "clientId", "my-client",
                "scopes", "openid profile",
                "redirectUri", "http://127.0.0.1:1984/oauth/callback"));
        assertTrue(url.contains("response_type=code"));
        assertTrue(url.contains("client_id=my-client"));
        assertTrue(url.contains("code_challenge="));
        assertTrue(url.contains("code_challenge_method=S256"));
        assertTrue(url.contains("state="));
        assertTrue(url.contains("test-conn%7C") || url.contains("test-conn|"), "state must carry the connectionId");
    }

    @Test
    void startRejectsInvalidConnectionId() {
        OAuth2Flow flow = new OAuth2Flow(new KeychainTest.FakeKeychain());
        assertThrows(IllegalArgumentException.class, () -> flow.start(Map.of(
                "connectionId", "bad/id",
                "authUrl", "https://auth.example.com/authorize",
                "tokenUrl", "https://auth.example.com/token",
                "clientId", "c",
                "redirectUri", "http://127.0.0.1:1984/oauth/callback")));
    }

    @Test
    void callbackExchangesCodeAndStoresTokens() throws Exception {
        var server = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String receivedState = null;
        String receivedVerifier = null;
        final String[][] fields = new String[2][2];
        fields[0] = new String[] { "state", "" };
        fields[1] = new String[] { "verifier", "" };
        server.createContext("/token", ctx -> {
            String body = new String(ctx.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, String> form = parseForm(body);
            fields[0][1] = form.get("state");
            fields[1][1] = form.get("code_verifier");
            String json = "{\"access_token\":\"acc-token-123\",\"token_type\":\"Bearer\",\"expires_in\":3600,\"refresh_token\":\"ref-456\",\"scope\":\"openid\"}";
            var b = json.getBytes(StandardCharsets.UTF_8);
            ctx.getResponseHeaders().add("Content-Type", "application/json");
            ctx.sendResponseHeaders(200, b.length);
            try (var os = ctx.getResponseBody()) { os.write(b); } catch (Exception ignored) { }
        });
        server.start();
        try {
            String tokenUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/token";
            KeychainTest.FakeKeychain keychain = new KeychainTest.FakeKeychain();
            OAuth2Flow flow = new OAuth2Flow(keychain);

            String authorizeUrl = flow.start(Map.of(
                    "connectionId", "conn1",
                    "authUrl", "https://auth.example.com/authorize",
                    "tokenUrl", tokenUrl,
                    "clientId", "test-client",
                    "redirectUri", "http://127.0.0.1:1984/oauth/callback"));
            String state = extractParam(authorizeUrl, "state");

            // the provider would redirect with code + the state we sent
            Map<String, Object> res = flow.callback("auth-code-789", state);
            assertTrue((Boolean) res.get("ok"));
            assertEquals("Bearer", res.get("tokenType"));

            // tokens must be in the keychain, not in memory or the browser
            assertEquals("acc-token-123", keychain.get(SecretStorePort.HTTP_SERVICE, "oauth:conn1:access_token"));
            assertEquals("ref-456", keychain.get(SecretStorePort.HTTP_SERVICE, "oauth:conn1:refresh_token"));
            // the exchange must include a code_verifier
            assertTrue(fields[1][1] != null && !fields[1][1].isBlank(), "token endpoint must receive code_verifier");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void callbackRejectsUnknownState() {
        OAuth2Flow flow = new OAuth2Flow(new KeychainTest.FakeKeychain());
        assertThrows(IllegalArgumentException.class, () -> flow.callback("code", "unknown|random"));
    }

    @Test
    void disconnectRemovesTokens() {
        KeychainTest.FakeKeychain keychain = new KeychainTest.FakeKeychain();
        OAuth2Flow flow = new OAuth2Flow(keychain);
        keychain.put(SecretStorePort.HTTP_SERVICE, "oauth:conn1:access_token", "x");
        keychain.put(SecretStorePort.HTTP_SERVICE, "oauth:conn1:refresh_token", "r");
        assertTrue(flow.connected("conn1"));
        flow.disconnect("conn1");
        assertFalse(flow.connected("conn1"));
        assertNull(keychain.get(SecretStorePort.HTTP_SERVICE, "oauth:conn1:access_token"));
    }

    private static String extractParam(String url, String name) {
        String[] pairs = url.split("&");
        for (String p : pairs) {
            if (p.startsWith(name + "=")) {
                return java.net.URLDecoder.decode(p.substring(name.length() + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static Map<String, String> parseForm(String body) {
        Map<String, String> out = new java.util.HashMap<>();
        for (String pair : body.split("&")) {
            int i = pair.indexOf('=');
            if (i < 0) continue;
            try {
                out.put(URLDecoder(pair.substring(0, i)), URLDecoder(pair.substring(i + 1)));
            } catch (Exception ignored) { }
        }
        return out;
    }

    private static String URLDecoder(String s) {
        return java.net.URLDecoder.decode(s, StandardCharsets.UTF_8);
    }
}
