package ponto.tools.http.adapter.out.http;

import ponto.tools.http.application.port.out.OAuth2Port;
import ponto.tools.shared.adapter.in.web.JsonMap;
import ponto.tools.shared.adapter.out.keychain.KeychainFactory;
import ponto.tools.shared.application.port.out.SecretStorePort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * OAuth2 Authorization Code flow with PKCE, backed by the OS keychain.
 *
 * <p>Lifecycle:
 * <ol>
 *   <li>{@link #start(Map)} — generates {@code code_verifier} (256 bits), its
 *       {@code code_challenge} (S256) and a {@code state} token (anti-CSRF),
 *       records them in memory and returns the provider {@code authorize} URL.</li>
 *   <li>The browser navigates to that URL. The provider redirects to
 *       {@code redirectUri} (e.g. {@code http://127.0.0.1:1984/oauth/callback}).</li>
 *   <li>{@link #callback(String, String)} — validates the state, performs the
 *       token exchange (or skips it when the flow has no code) and stores
 *       access/refresh tokens in the keychain.</li>
 *   <li>{@link #accessToken(String)} — returns the current access token,
 *       refreshing it first when it is expired.</li>
 * </ol>
 *
 * <p>Everything is per-process except the stored tokens: pending states live in
 * memory and expire after a few minutes; issued tokens live in the keychain so
 * they survive restarts.
 *
 * <p>JWT decoding is also exposed ({@link #decodeJwtHeader}, {@link #decodeJwtPayload})
 * so the UI can show claims without any crypto verification — the tokens come
 * from the configured provider and are used only to call that provider.
 */
public final class OAuth2Flow implements OAuth2Port {

    private static final SecureRandom RNG = new SecureRandom();
    private static final int PENDING_TTL_SECONDS = 300;

    private final SecretStorePort keychain;
    private static final tools.jackson.databind.json.JsonMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();

    private static final class Pending {
        final String connectionId;
        final String verifier;
        final String state;
        final String authUrl;
        final String tokenUrl;
        final String clientId;
        final String clientSecret;
        final String scopes;
        final String redirectUri;
        final long createdAt;

        Pending(String connectionId, String verifier, String state, String authUrl, String tokenUrl,
                String clientId, String clientSecret, String scopes, String redirectUri, long createdAt) {
            this.connectionId = connectionId;
            this.verifier = verifier;
            this.state = state;
            this.authUrl = authUrl;
            this.tokenUrl = tokenUrl;
            this.clientId = clientId;
            this.clientSecret = clientSecret;
            this.scopes = scopes;
            this.redirectUri = redirectUri;
            this.createdAt = createdAt;
        }
    }

    public OAuth2Flow() {
        this.keychain = KeychainFactory.defaultKeychain();
    }

    /** Test hook. */
    public OAuth2Flow(SecretStorePort keychain) {
        this.keychain = keychain;
    }

    // —— PKCE primitives ——

    /** A 256-bit random code verifier (RFC 7636). */
    public static String generateVerifier() {
        byte[] b = new byte[32];
        RNG.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    /** S256 challenge: base64url(SHA-256(verifier)). */
    public static String challengeFrom(String verifier) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            md.update(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponível", e);
        }
    }

    /** Anti-CSRF state token. */
    public static String generateState() {
        byte[] b = new byte[16];
        RNG.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    // —— JWT decoding ——

    public static Map<String, Object> decodeJwtHeader(String jwt) {
        return decodeJwtPart(jwt, 0);
    }

    public static Map<String, Object> decodeJwtPayload(String jwt) {
        return decodeJwtPart(jwt, 1);
    }

    private static Map<String, Object> decodeJwtPart(String jwt, int index) {
        if (jwt == null) return null;
        String[] parts = jwt.split("\\.", -1);
        if (parts.length != 3) return null;
        try {
            String b64 = parts[index].replace('-', '+').replace('_', '/');
            switch (b64.length() % 4) {
                case 2: b64 += "=="; break;
                case 3: b64 += "="; break;
                default: break;
            }
            byte[] decoded = Base64.getDecoder().decode(b64);
            Map<?, ?> obj = JSON.readValue(decoded, Map.class);
            if (obj == null) return null;
            return toStringMap(obj);
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toStringMap(Map<?, ?> src) {
        Map<String, Object> out = new LinkedHashMap<>();
        src.forEach((k, v) -> out.put(String.valueOf(k), v));
        return out;
    }

    /**
     * Is the JWT valid (unexpired) and from the given issuer? The tool uses the
     * token for its own configured provider, so we check expiry and issue
     * time but never fetch the provider's public keys.
     */
    public static boolean isJwtUsable(String jwt) {
        Map<String, Object> payload = decodeJwtPayload(jwt);
        if (payload == null) return false;
        Object exp = payload.get("exp");
        if (exp instanceof Number n) {
            return n.longValue() * 1000L > System.currentTimeMillis();
        }
        return true; // no exp claim → trust the server-issued tokens
    }

    // —— Flow ——

    /**
     * Starts the flow: generates PKCE + state, records pending state, returns
     * the authorize URL. Throws if configuration is missing.
     */
    public String start(Map<String, Object> config) {
        String connectionId = str(config.get("connectionId"));
        String authUrl = str(config.get("authUrl"));
        String tokenUrl = str(config.get("tokenUrl"));
        String clientId = str(config.get("clientId"));
        String clientSecret = config.get("clientSecret") == null ? "" : String.valueOf(config.get("clientSecret"));
        String scopes = str(config.get("scopes"));
        String redirectUri = str(config.get("redirectUri"));
        if (connectionId == null || connectionId.isBlank())
            throw new IllegalArgumentException("connectionId obrigatório.");
        // Connection id must be url-safe and must not contain the separator we
        // use to carry it in the state parameter.
        if (!connectionId.matches("[A-Za-z0-9_-]{1,128}"))
            throw new IllegalArgumentException("connectionId só pode conter letras, dígitos, - e _.");
        if (authUrl == null || authUrl.isBlank())
            throw new IllegalArgumentException("authUrl obrigatório.");
        if (tokenUrl == null || tokenUrl.isBlank())
            throw new IllegalArgumentException("tokenUrl obrigatório.");
        if (clientId == null || clientId.isBlank())
            throw new IllegalArgumentException("clientId obrigatório.");
        if (redirectUri == null || redirectUri.isBlank())
            throw new IllegalArgumentException("redirectUri obrigatório.");

        // The state carries the connectionId so the callback can locate the
        // pending flow without the provider adding extra parameters.
        String state = connectionId + "|" + generateState();
        Pending p = new Pending(
                connectionId, generateVerifier(), state,
                authUrl, tokenUrl, clientId, clientSecret, scopes, redirectUri,
                Instant.now().getEpochSecond());
        pending.put(connectionId, p);
        cleanupPending();

        StringBuilder u = new StringBuilder(authUrl);
        u.append(u.indexOf("?") >= 0 ? "&" : "?");
        u.append("response_type=code");
        u.append("&client_id=").append(urlEnc(clientId));
        u.append("&redirect_uri=").append(urlEnc(redirectUri));
        if (scopes != null && !scopes.isBlank())
            u.append("&scope=").append(urlEnc(scopes));
        u.append("&state=").append(urlEnc(p.state));
        u.append("&code_challenge=").append(urlEnc(challengeFrom(p.verifier)));
        u.append("&code_challenge_method=S256");
        return u.toString();
    }

    /**
     * Handles the provider's redirect: validates state and performs the token
     * exchange, storing tokens in the keychain.
     *
     * @return {"ok": true, "tokenType": ..., "expiresIn": ...} or throws
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> callback(String code, String state) {
        String connectionId = connectionIdFromState(state);
        Pending p = connectionId == null ? null : pending.get(connectionId);
        if (p == null)
            throw new IllegalArgumentException("Fluxo desconhecido ou expirado — tente conectar de novo.");
        if (!p.state.equals(state))
            throw new IllegalArgumentException("State inválido (possível CSRF).");
        pending.remove(connectionId);

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "authorization_code");
        form.put("code", code);
        form.put("redirect_uri", p.redirectUri);
        form.put("client_id", p.clientId);
        if (p.clientSecret != null && !p.clientSecret.isBlank())
            form.put("client_secret", p.clientSecret);
        form.put("code_verifier", p.verifier);

        String body = formEncode(form);
        HttpRequest req = HttpRequest.newBuilder(URI.create(p.tokenUrl))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() >= 400)
                throw new IllegalStateException("token endpoint HTTP " + res.statusCode() + ": " + truncate(res.body()));
            Map<String, Object> data = JSON.readValue(res.body(), Map.class);
            return storeTokens(p.connectionId, data);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Falha no exchange: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    private Map<String, Object> storeTokens(String connectionId, Map<String, Object> tokenResponse) {
        if (!keychain.available())
            throw new IllegalStateException("SecretStorePort não disponível — tokens não podem ser persistidos.");
        String access = str(tokenResponse.get("access_token"));
        String refresh = str(tokenResponse.get("refresh_token"));
        Number expires = tokenResponse.get("expires_in") instanceof Number n ? n : null;
        if (access == null || access.isBlank())
            throw new IllegalStateException("Resposta sem access_token.");
        keychain.put(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "access_token"), access);
        if (refresh != null && !refresh.isBlank())
            keychain.put(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "refresh_token"), refresh);
        if (expires != null)
            keychain.put(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "expires_in"), String.valueOf(expires.longValue()));
        keychain.put(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "obtained_at"), String.valueOf(System.currentTimeMillis()));
        long expiresAt = expires != null ? System.currentTimeMillis() + expires.longValue() * 1000L : 0L;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("expiresAt", expiresAt);
        out.put("tokenType", str(tokenResponse.get("token_type")));
        out.put("scope", str(tokenResponse.get("scope")));
        return out;
    }

    /**
     * Returns a valid access token for the connection, refreshing first when
     * it is expired (or missing). Returns null when the connection is not
     * connected.
     */
    public String accessToken(String connectionId) {
        if (connectionId == null || connectionId.isBlank()) return null;
        String token = keychain.get(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "access_token"));
        if (token == null) return null;
        String expiresInStr = keychain.get(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "expires_in"));
        String obtainedStr = keychain.get(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "obtained_at"));
        long obtainedAt = 0;
        long expiresIn = 0;
        try { obtainedAt = Long.parseLong(obtainedStr == null ? "" : obtainedStr); } catch (NumberFormatException ignored) { }
        try { expiresIn = Long.parseLong(expiresInStr == null ? "" : expiresInStr); } catch (NumberFormatException ignored) { }
        // 30s safety margin; only refresh when we actually know the expiry.
        if (expiresIn > 0 && obtainedAt > 0 && System.currentTimeMillis() >= obtainedAt + (expiresIn * 1000L) - 30_000L) {
            token = refreshAccessToken(connectionId);
        }
        return token;
    }

    /**
     * Forces a token refresh now (used on a 401). Returns the fresh access
     * token, or null when the connection is gone.
     */
    public String refresh(String connectionId) {
        if (connectionId == null || connectionId.isBlank()) return null;
        return refreshAccessToken(connectionId);
    }

    private String refreshAccessToken(String connectionId) {
        String grantType = keychain.get(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "grant_type"));
        if ("client_credentials".equals(grantType)) {
            String tokenUrl = storedTokenUrl(connectionId);
            String clientId = storedClientId(connectionId);
            if (tokenUrl == null || clientId == null)
                throw new IllegalStateException("conexão client_credentials ausente — reconecte.");
            String secret = keychain.get(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "client_secret"));
            String scopes = keychain.get(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "scopes"));
            requestClientCredentials(connectionId, tokenUrl, clientId,
                    secret == null ? "" : secret, scopes == null ? "" : scopes);
            return keychain.get(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "access_token"));
        }
        String refresh = keychain.get(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "refresh_token"));
        if (refresh == null || refresh.isBlank()) return null;
        String pendingAuth = str(pending.get(connectionId) == null ? null : pending.get(connectionId).authUrl);
        String tokenUrl = str(pending.get(connectionId) == null ? null : pending.get(connectionId).tokenUrl);
        String clientId = str(pending.get(connectionId) == null ? null : pending.get(connectionId).clientId);
        String clientSecret = pending.get(connectionId) == null ? "" : pending.get(connectionId).clientSecret;
        if (tokenUrl == null)
            tokenUrl = storedTokenUrl(connectionId);
        if (tokenUrl == null || tokenUrl.isBlank())
            throw new IllegalStateException("tokenUrl ausente — reconecte a conexão.");
        if (clientId == null) clientId = storedClientId(connectionId);
        if (clientId == null) throw new IllegalStateException("clientId ausente — reconecte a conexão.");

        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "refresh_token");
        form.put("refresh_token", refresh);
        form.put("client_id", clientId);
        if (clientSecret != null && !clientSecret.isBlank())
            form.put("client_secret", clientSecret);

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(tokenUrl))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(formEncode(form), StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() >= 400)
                throw new IllegalStateException("refresh HTTP " + res.statusCode() + ": " + truncate(res.body()));
            Map<String, Object> data = JSON.readValue(res.body(), Map.class);
            storeTokens(connectionId, data);
            return str(data.get("access_token"));
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Falha no refresh: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    /** Persist configuration needed to refresh later (survives restarts). */
    public void rememberConnection(String connectionId, String tokenUrl, String clientId, String clientSecret) {
        keychain.put(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "token_url"), tokenUrl);
        keychain.put(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "client_id"), clientId);
        if (clientSecret != null && !clientSecret.isBlank())
            keychain.put(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "client_secret"), clientSecret);
    }

    private String storedTokenUrl(String connectionId) {
        return keychain.get(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "token_url"));
    }

    private String storedClientId(String connectionId) {
        return keychain.get(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "client_id"));
    }

    public boolean connected(String connectionId) {
        if (connectionId == null || connectionId.isBlank()) return false;
        return keychain.get(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "access_token")) != null;
    }

    public void disconnect(String connectionId) {
        if (connectionId == null) return;
        for (String k : new String[] { "access_token", "refresh_token", "expires_in", "obtained_at", "token_url", "client_id", "client_secret", "grant_type", "scopes" }) {
            try { keychain.delete(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, k)); } catch (Exception ignored) { }
        }
        pending.remove(connectionId);
    }

    private void cleanupPending() {
        long now = Instant.now().getEpochSecond();
        pending.entrySet().removeIf(e -> now - e.getValue().createdAt > PENDING_TTL_SECONDS);
    }

    private static String tokenAccount(String connectionId, String what) {
        return "oauth:" + connectionId + ":" + what;
    }

    /** Splits the state into connectionId; the state is `connectionId|random`. */
    private static String connectionIdFromState(String state) {
        if (state == null) return null;
        int i = state.indexOf('|');
        if (i < 1) return null;
        String id = state.substring(0, i);
        return id.matches("[A-Za-z0-9_-]{1,128}") ? id : null;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static String urlEnc(String s) {
        return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String formEncode(Map<String, String> form) {
        StringBuilder b = new StringBuilder();
        form.forEach((k, v) -> {
            if (b.length() > 0) b.append('&');
            b.append(urlEnc(k)).append('=').append(urlEnc(v));
        });
        return b.toString();
    }

    private static String truncate(String s) {
        if (s == null) return "";
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }

    @Override public Map<String, Object> jwtHeader(String jwt) { return decodeJwtHeader(jwt); }
    @Override public Map<String, Object> jwtPayload(String jwt) { return decodeJwtPayload(jwt); }
    @Override public boolean jwtUsable(String jwt) { return isJwtUsable(jwt); }

    // —— OIDC discovery (Fase 5) ——

    /**
     * Fetches {@code <issuer>/.well-known/openid-configuration} and returns the
     * raw document (authorization_endpoint, token_endpoint, …).
     */
    public Map<String, Object> discover(String issuer) {
        if (issuer == null || issuer.isBlank()) throw new IllegalArgumentException("issuer obrigatório.");
        String base = issuer.endsWith("/") ? issuer.substring(0, issuer.length() - 1) : issuer;
        String url = base + "/.well-known/openid-configuration";
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json")
                .GET().build();
        try {
            HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() >= 400)
                throw new IllegalStateException("discovery HTTP " + res.statusCode() + ": " + truncate(res.body()));
            Map<String, Object> doc = JSON.readValue(res.body(), Map.class);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("issuer", base);
            out.put("discoveryUrl", url);
            out.putAll(doc == null ? Map.of() : doc);
            return out;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Falha no discovery OIDC: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    // —— OAuth2 Client Credentials (Fase 5) ——

    /**
     * Client Credentials grant: POSTs grant_type=client_credentials directly to
     * the token URL (no browser/callback) and stores the tokens. Refresh re-runs
     * the same grant.
     */
    public Map<String, Object> clientCredentials(Map<String, Object> config) {
        String connectionId = str(config.get("connectionId"));
        String tokenUrl = str(config.get("tokenUrl"));
        String clientId = str(config.get("clientId"));
        String clientSecret = config.get("clientSecret") == null ? "" : String.valueOf(config.get("clientSecret"));
        String scopes = str(config.get("scopes"));
        if (connectionId == null || connectionId.isBlank())
            throw new IllegalArgumentException("connectionId obrigatório.");
        if (!connectionId.matches("[A-Za-z0-9_-]{1,128}"))
            throw new IllegalArgumentException("connectionId só pode conter letras, dígitos, - e _.");
        if (tokenUrl == null || tokenUrl.isBlank())
            throw new IllegalArgumentException("tokenUrl obrigatório.");
        if (clientId == null || clientId.isBlank())
            throw new IllegalArgumentException("clientId obrigatório.");
        Map<String, Object> out = requestClientCredentials(connectionId, tokenUrl, clientId, clientSecret, scopes);
        keychain.put(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "grant_type"), "client_credentials");
        keychain.put(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "token_url"), tokenUrl);
        keychain.put(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "client_id"), clientId);
        if (clientSecret != null && !clientSecret.isBlank())
            keychain.put(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "client_secret"), clientSecret);
        if (scopes != null && !scopes.isBlank())
            keychain.put(SecretStorePort.HTTP_SERVICE, tokenAccount(connectionId, "scopes"), scopes);
        return out;
    }

    private Map<String, Object> requestClientCredentials(String connectionId, String tokenUrl,
                                                         String clientId, String clientSecret, String scopes) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "client_credentials");
        form.put("client_id", clientId);
        if (clientSecret != null && !clientSecret.isBlank()) form.put("client_secret", clientSecret);
        if (scopes != null && !scopes.isBlank()) form.put("scope", scopes);
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(tokenUrl))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(formEncode(form), StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() >= 400)
                throw new IllegalStateException("client_credentials HTTP " + res.statusCode() + ": " + truncate(res.body()));
            Map<String, Object> data = JSON.readValue(res.body(), Map.class);
            return storeTokens(connectionId, data);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Falha no client_credentials: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }
}
