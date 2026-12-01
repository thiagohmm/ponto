package ponto.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class HttpRoutes {

    private final HttpExecutor executor = new HttpExecutor();
    private final CollectionStore collection;
    private final RemoteSync remote;
    private final String windowsHost;
    private final KeepScreenOn keepScreenOn;
    private final long defaultMaxBytes;
    private final Keychain keychain;
    private final OAuth2Flow oauth;

    HttpRoutes(CollectionStore collection, RemoteSync remote, String windowsHost, KeepScreenOn keepScreenOn) {
        this(collection, remote, windowsHost, keepScreenOn, HttpExecutor.DEFAULT_MAX_BYTES);
    }

    HttpRoutes(CollectionStore collection, RemoteSync remote, String windowsHost, KeepScreenOn keepScreenOn, long defaultMaxBytes) {
        this(collection, remote, windowsHost, keepScreenOn, defaultMaxBytes, Keychain.defaultKeychain(), new OAuth2Flow());
    }

    HttpRoutes(CollectionStore collection, RemoteSync remote, String windowsHost, KeepScreenOn keepScreenOn, long defaultMaxBytes, Keychain keychain, OAuth2Flow oauth) {
        this.collection = collection;
        this.remote = remote;
        this.windowsHost = windowsHost == null || windowsHost.isBlank() ? null : windowsHost;
        this.keepScreenOn = keepScreenOn;
        this.defaultMaxBytes = defaultMaxBytes;
        this.keychain = keychain == null ? Keychain.defaultKeychain() : keychain;
        this.oauth = oauth == null ? new OAuth2Flow() : oauth;
    }

    void register(Javalin app) {
        app.post("/api/send", this::send);
        app.post("/api/import-curl", this::importCurl);
        app.get("/api/collection", this::getCollection);
        app.put("/api/collection", this::putCollection);
        app.get("/api/remote", this::getRemote);
        app.put("/api/remote", this::putRemote);
        app.post("/api/remote/pull", this::pullRemote);
        app.post("/api/remote/push", this::pushRemote);
        app.get("/api/keep-screen-on", this::getKeepScreenOn);
        app.put("/api/keep-screen-on", this::putKeepScreenOn);
        app.get("/api/keychain/status", this::keychainStatus);
        app.put("/api/keychain/set", this::keychainSet);
        app.delete("/api/keychain/delete", this::keychainDelete);
        app.post("/api/oauth/start", this::oauthStart);
        app.get("/api/oauth/status", this::oauthStatus);
        app.post("/api/oauth/refresh", this::oauthRefresh);
        app.post("/api/oauth/disconnect", this::oauthDisconnect);
        app.post("/api/openapi/import", this::openApiImport);
        app.get("/api/health", ctx -> ctx.json(Map.of("ok", true)));
    }

    void registerCallback(Javalin app) {
        // Callback of the OAuth2 flow — browser navigation from the provider,
        // outside /api/ so the security guard does not require the token.
        // The token (if present) is intentionally absent; state + PKCE make
        // this safe.
        app.get("/oauth/callback", this::oauthCallback);
    }

    // —— Keychain (Fase 1/2) ——
    // The secret is written by the server only and never returned to the
    // browser; /api/keychain/resolve is intentionally not exposed. Resolution
    // happens inside the send pipeline so the value only ever flows to the
    // target API.
    private void keychainStatus(Context ctx) {
        ctx.json(Map.of("available", keychain.available()));
    }

    @SuppressWarnings("unchecked")
    private void keychainSet(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        String account = body == null ? null : String.valueOf(body.get("account"));
        Object secret = body == null ? null : body.get("secret");
        if (account == null || account.isBlank()) {
            ctx.status(400).json(Map.of("error", "account obrigatório."));
            return;
        }
        if (secret == null || secret.toString().isEmpty()) {
            ctx.status(400).json(Map.of("error", "secret obrigatório."));
            return;
        }
        if (!keychain.available()) {
            ctx.status(400).json(Map.of("error", "Keychain não disponível neste computador."));
            return;
        }
        try {
            keychain.put(Keychain.SERVICE, account.trim(), secret.toString());
            ctx.json(Map.of("ok", true));
        } catch (Exception e) {
            ctx.status(500).json(Map.of("error", e.getMessage() == null ? "Falha ao gravar no keychain." : e.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    private void keychainDelete(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        String account = body == null ? null : String.valueOf(body.get("account"));
        if (account == null || account.isBlank()) {
            ctx.status(400).json(Map.of("error", "account obrigatório."));
            return;
        }
        if (!keychain.available()) {
            ctx.status(400).json(Map.of("error", "Keychain não disponível neste computador."));
            return;
        }
        try {
            keychain.delete(Keychain.SERVICE, account.trim());
            ctx.json(Map.of("ok", true));
        } catch (Exception e) {
            ctx.status(500).json(Map.of("error", e.getMessage() == null ? "Falha ao apagar do keychain." : e.getMessage()));
        }
    }

    private void getKeepScreenOn(Context ctx) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("supported", keepScreenOn != null && keepScreenOn.isSupported());
        out.put("active", keepScreenOn != null && keepScreenOn.isActive());
        out.put("starting", keepScreenOn != null && keepScreenOn.isStarting());
        String err = keepScreenOn == null ? null : keepScreenOn.lastError();
        if (err != null && !err.isBlank()) {
            out.put("error", err);
        }
        ctx.json(out);
    }

    private void putKeepScreenOn(Context ctx) {
        if (keepScreenOn == null || !keepScreenOn.isSupported()) {
            ctx.status(400).json(Map.of("error", "Recurso disponível apenas no Windows/WSL2."));
            return;
        }
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        boolean enabled = body != null && Boolean.TRUE.equals(body.get("enabled"));
        if (enabled) {
            keepScreenOn.start();
        } else {
            keepScreenOn.stop();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("supported", true);
        out.put("active", keepScreenOn.isActive());
        String err = keepScreenOn.lastError();
        if (err != null && !err.isBlank()) {
            out.put("error", err);
        }
        ctx.json(out);
    }

    private void getCollection(Context ctx) {
        try {
            ctx.json(collection.load());
        } catch (Exception e) {
            ctx.status(500).json(Map.of("error", e.getMessage() == null ? "Falha ao ler collection." : e.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    private void putCollection(Context ctx) {
        try {
            Map<String, Object> body = ctx.bodyAsClass(Map.class);
            if (body == null) {
                ctx.status(400).json(Map.of("error", "Corpo inválido."));
                return;
            }
            Map<String, Object> saved = collection.save(body);
            // best-effort push to Ponto DB
            RemoteSync.Config cfg = remote.loadConfig();
            if (remote.configured(cfg)) {
                try {
                    Map<String, Object> pushed = remote.push(cfg, saved);
                    if (pushed.get("revision") != null) {
                        saved.put("remoteRevision", pushed.get("revision"));
                    }
                    saved.put("synced", true);
                } catch (Exception e) {
                    saved.put("synced", false);
                    saved.put("syncError", e.getMessage());
                }
            }
            ctx.json(saved);
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            ctx.status(500).json(Map.of("error", e.getMessage() == null ? "Falha ao gravar collection." : e.getMessage()));
        }
    }

    private void getRemote(Context ctx) {
        RemoteSync.Config cfg = remote.loadConfig();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("url", cfg.url());
        out.put("user", cfg.user());
        out.put("password", cfg.password().isEmpty() ? "" : "********");
        out.put("hasPassword", !cfg.password().isEmpty());
        out.put("companyId", cfg.companyId());
        out.put("enabled", cfg.enabled());
        out.put("configured", remote.configured(cfg));
        out.put("configPath", remote.configPath().toString());
        ctx.json(out);
    }

    @SuppressWarnings("unchecked")
    private void putRemote(Context ctx) {
        try {
            Map<String, Object> body = ctx.bodyAsClass(Map.class);
            if (body == null) {
                ctx.status(400).json(Map.of("error", "Corpo inválido."));
                return;
            }
            RemoteSync.Config cur = remote.loadConfig();
            String url = str(body.get("url"), cur.url());
            String user = str(body.get("user"), cur.user());
            String password = str(body.get("password"), cur.password());
            if ("********".equals(password)) password = cur.password();
            int companyId = body.get("companyId") instanceof Number n ? n.intValue() : cur.companyId();
            boolean enabled = body.get("enabled") == null ? cur.enabled() : Boolean.TRUE.equals(body.get("enabled"));
            RemoteSync.Config saved = remote.saveConfig(new RemoteSync.Config(url, user, password, companyId, enabled));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("url", saved.url());
            out.put("user", saved.user());
            out.put("hasPassword", !saved.password().isEmpty());
            out.put("companyId", saved.companyId());
            out.put("enabled", saved.enabled());
            out.put("configured", remote.configured(saved));
            out.put("ok", true);
            ctx.json(out);
        } catch (Exception e) {
            ctx.status(400).json(Map.of("error", e.getMessage() == null ? "Falha ao salvar." : e.getMessage()));
        }
    }

    private void pullRemote(Context ctx) {
        try {
            RemoteSync.Config cfg = remote.loadConfig();
            if (!remote.configured(cfg)) {
                ctx.status(400).json(Map.of("error", "Configure URL, usuário e senha do Ponto (aba Sync)."));
                return;
            }
            Map<String, Object> remoteData = remote.pull(cfg);
            Map<String, Object> saved = collection.save(remoteData);
            saved.put("synced", true);
            saved.put("source", "remote");
            ctx.json(saved);
        } catch (Exception e) {
            ctx.status(502).json(Map.of("error", e.getMessage() == null ? "Falha no pull." : e.getMessage()));
        }
    }

    private void pushRemote(Context ctx) {
        try {
            RemoteSync.Config cfg = remote.loadConfig();
            if (!remote.configured(cfg)) {
                ctx.status(400).json(Map.of("error", "Configure URL, usuário e senha do Ponto (aba Sync)."));
                return;
            }
            Map<String, Object> local = collection.load();
            Map<String, Object> pushed = remote.push(cfg, local);
            pushed.put("synced", true);
            ctx.json(pushed);
        } catch (Exception e) {
            ctx.status(502).json(Map.of("error", e.getMessage() == null ? "Falha no push." : e.getMessage()));
        }
    }

    private void send(Context ctx) {
        SendIn in = ctx.bodyAsClass(SendIn.class);
        if (in == null) {
            ctx.status(400).json(Map.of("error", "Corpo inválido."));
            return;
        }
        List<HttpExecutor.Header> headers = new ArrayList<>();
        if (in.headers != null) {
            for (HeaderIn h : in.headers) {
                if (h == null || h.name == null || h.name.isBlank()) continue;
                if (h.enabled != null && !h.enabled) continue;
                headers.add(new HttpExecutor.Header(h.name, h.value == null ? "" : h.value));
            }
        }
        String url = in.url;
        String resolved = url;
        boolean mapped = false;
        if (Boolean.TRUE.equals(in.mapWindowsHost) && windowsHost != null) {
            resolved = Wsl.mapLocalhostToWindows(url, windowsHost);
            mapped = resolved != null && !resolved.equals(url);
        }
        // Fase 2 — resolve secret variables from the keychain (server-side only).
        // The browser only sends the placeholder keys; values never leave this process.
        try {
            resolved = resolveSecrets(resolved, in.secretKeys);
            headers = resolveSecretsInHeaders(headers, in.secretKeys);
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage()));
            return;
        }
        String body = in.body == null ? "" : in.body;
        try {
            body = resolveSecrets(body, in.secretKeys);
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage()));
            return;
        }
        // Fase 3 — inject OAuth2 bearer token for the connection.
        String oauthConnectionId = in.oauthConnectionId;
        boolean useOAuth = oauthConnectionId != null && !oauthConnectionId.isBlank();
        if (useOAuth) {
            String token;
            try {
                token = oauth.accessToken(oauthConnectionId);
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", "Falha no OAuth2: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())));
                return;
            }
            if (token == null || token.isBlank()) {
                ctx.status(400).json(Map.of("error", "OAuth2 não conectado ou refresh falhou. Reconecte a conexão."));
                return;
            }
            headers = withOAuthBearer(headers, token);
        }
        long maxBytes = in.maxBytes == null ? defaultMaxBytes : in.maxBytes;
        HttpExecutor.Response res = executor.send(new HttpExecutor.Request(
                in.method,
                resolved,
                headers,
                body,
                in.followRedirects == null || in.followRedirects,
                in.timeoutSeconds == null ? 30 : in.timeoutSeconds,
                maxBytes
        ));
        // Fase 3 — retry once on 401 with a freshly refreshed token.
        if (useOAuth && res.status() == 401) {
            String fresh;
            try {
                fresh = oauth.refresh(oauthConnectionId);
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", "Falha ao renovar token OAuth2: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())));
                return;
            }
            if (fresh != null && !fresh.isBlank()) {
                headers = withOAuthBearer(headers, fresh);
                res = executor.send(new HttpExecutor.Request(
                        in.method, resolved, headers, body,
                        in.followRedirects == null || in.followRedirects,
                        in.timeoutSeconds == null ? 30 : in.timeoutSeconds,
                        maxBytes
                ));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", res.status());
        out.put("statusText", res.statusText());
        out.put("elapsedMs", res.elapsedMs());
        out.put("contentType", res.contentType());
        out.put("body", res.body());
        out.put("bodyBase64", res.bodyBase64());
        out.put("bodyBytes", res.body() == null ? 0 : res.body().length());
        out.put("error", res.error());
        out.put("url", resolved);
        if (res.truncated()) {
            out.put("truncated", true);
            out.put("truncatedBytes", res.truncatedBytes());
            out.put("maxBytes", maxBytes);
        }
        if (mapped) out.put("mappedFrom", url);
        List<Map<String, String>> hs = new ArrayList<>();
        for (HttpExecutor.Header h : res.headers()) {
            hs.add(Map.of("name", h.name(), "value", h.value() == null ? "" : h.value()));
        }
        out.put("headers", hs);
        // Fase 3 — attach OAuth2 connection info when connected.
        if (useOAuth && oauth.connected(oauthConnectionId)) {
            String tok = oauth.accessToken(oauthConnectionId);
            Map<String, Object> jwtHeader = tok == null ? null : OAuth2Flow.decodeJwtHeader(tok);
            Map<String, Object> jwtPayload = tok == null ? null : OAuth2Flow.decodeJwtPayload(tok);
            if (jwtHeader != null || jwtPayload != null) {
                out.put("oauth", Map.of("header", jwtHeader == null ? Map.of() : jwtHeader,
                        "payload", jwtPayload == null ? Map.of() : jwtPayload));
            }
        }
        ctx.json(out);
    }

    private static List<HttpExecutor.Header> withOAuthBearer(List<HttpExecutor.Header> headers, String token) {
        List<HttpExecutor.Header> out = new ArrayList<>();
        for (HttpExecutor.Header h : headers) {
            if (h != null && h.name() != null && h.name().equalsIgnoreCase("authorization")) continue;
            out.add(h);
        }
        out.add(new HttpExecutor.Header("Authorization", "Bearer " + token));
        return out;
    }

    /** Resolve {{secretKey}} placeholders in text. Throws on a missing secret. */
    private String resolveSecrets(String text, List<String> secretKeys) {
        if (text == null || secretKeys == null || secretKeys.isEmpty()) return text;
        String out = text;
        for (String key : secretKeys) {
            if (key == null || key.isBlank()) continue;
            String secret = keychain.get(Keychain.SERVICE, key);
            if (secret == null || secret.isEmpty()) {
                throw new IllegalArgumentException("Secret não encontrado no cofre: " + key);
            }
            out = out.replaceAll("\\{\\{\\s*" + java.util.regex.Pattern.quote(key) + "\\s*\\}\\}", secret);
        }
        return out;
    }

    private List<HttpExecutor.Header> resolveSecretsInHeaders(List<HttpExecutor.Header> headers, List<String> secretKeys) {
        List<HttpExecutor.Header> out = new ArrayList<>();
        for (HttpExecutor.Header h : headers) {
            out.add(new HttpExecutor.Header(h.name(), resolveSecrets(h.value(), secretKeys)));
        }
        return out;
    }

    // —— OAuth2 (Fase 3) ——

    @SuppressWarnings("unchecked")
    private void oauthStart(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        Map<String, Object> config = new java.util.HashMap<>();
        if (body != null) {
            body.forEach((k, v) -> { if (k != null) config.put(String.valueOf(k), v); });
        }
        String connectionId = String.valueOf(config.get("connectionId") == null ? "" : config.get("connectionId"));
        if (connectionId.isBlank()) {
            ctx.status(400).json(Map.of("error", "connectionId obrigatório."));
            return;
        }
        // Ensure the redirect URI always matches the running server (the
        // browser may not know the port).
        if (config.get("redirectUri") == null || String.valueOf(config.get("redirectUri")).isBlank()) {
            ctx.status(400).json(Map.of("error", "redirectUri obrigatório."));
            return;
        }
        try {
            String authorizeUrl = oauth.start(config);
            // Remember connection config for refreshes that happen after a restart.
            oauth.rememberConnection(connectionId,
                    str(config.get("tokenUrl"), ""), str(config.get("clientId"), ""), str(config.get("clientSecret"), ""));
            ctx.json(Map.of("ok", true, "authorizeUrl", authorizeUrl, "connectionId", connectionId));
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage()));
        }
    }

    private void oauthStatus(Context ctx) {
        String connectionId = ctx.queryParam("connectionId");
        if (connectionId == null || connectionId.isBlank()) {
            ctx.status(400).json(Map.of("error", "connectionId obrigatório."));
            return;
        }
        boolean connected = oauth.connected(connectionId);
        String token = connected ? oauth.accessToken(connectionId) : null;
        Map<String, Object> jwt = token == null ? null : OAuth2Flow.decodeJwtPayload(token);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("connected", connected);
        out.put("jwt", jwt == null ? Map.of() : jwt);
        out.put("jwtHeader", token == null ? Map.of() : (OAuth2Flow.decodeJwtHeader(token) == null ? Map.of() : OAuth2Flow.decodeJwtHeader(token)));
        out.put("jwtUsable", token == null ? false : OAuth2Flow.isJwtUsable(token));
        ctx.json(out);
    }

    @SuppressWarnings("unchecked")
    private void oauthRefresh(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        String connectionId = body == null ? null : String.valueOf(body.get("connectionId"));
        if (connectionId == null || connectionId.isBlank()) {
            ctx.status(400).json(Map.of("error", "connectionId obrigatório."));
            return;
        }
        try {
            String token = oauth.refresh(connectionId);
            ctx.json(Map.of("ok", true, "connected", token != null, "jwt", token == null ? Map.of() : (OAuth2Flow.decodeJwtPayload(token) == null ? Map.of() : OAuth2Flow.decodeJwtPayload(token))));
        } catch (Exception e) {
            ctx.status(400).json(Map.of("error", e.getMessage() == null ? "Falha ao renovar." : e.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    private void oauthDisconnect(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        String connectionId = body == null ? null : String.valueOf(body.get("connectionId"));
        if (connectionId == null || connectionId.isBlank()) {
            ctx.status(400).json(Map.of("error", "connectionId obrigatório."));
            return;
        }
        oauth.disconnect(connectionId);
        ctx.json(Map.of("ok", true));
    }

    private void oauthCallback(Context ctx) {
        String code = ctx.queryParam("code");
        String state = ctx.queryParam("state");
        String error = ctx.queryParam("error");
        String errorDesc = ctx.queryParam("error_description");
        ctx.contentType("text/html");
        if (error != null && !error.isBlank()) {
            ctx.status(400).result(oauthPage("Falha na conexão OAuth2", error + (errorDesc == null ? "" : ": " + errorDesc)));
            return;
        }
        if (code == null || state == null) {
            ctx.status(400).result(oauthPage("Callback incompleto", "Parâmetros code/state ausentes."));
            return;
        }
        try {
            Map<String, Object> res = oauth.callback(code, state);
            ctx.status(200).result(oauthPage("Conectado", "Token salvo no cofre do sistema. Pode fechar esta aba e voltar ao http-tool."));
        } catch (Exception e) {
            ctx.status(400).result(oauthPage("Falha na conexão OAuth2", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    private static String oauthPage(String title, String body) {
        return "<!doctype html><html><head><meta charset=\"utf-8\">"
                + "<title>" + title + "</title></head><body style=\"font-family:system-ui,sans-serif;background:#0f1419;color:#e5e7eb;display:flex;align-items:center;justify-content:center;min-height:100vh;margin:0\">"
                + "<div style=\"max-width:520px;padding:32px;border-radius:12px;background:#161c23;border:1px solid #2a3441\">"
                + "<h1 style=\"font-size:20px;margin:0 0 12px;color:#10b981\">" + title + "</h1>"
                + "<p style=\"margin:0;line-height:1.5\">" + body + "</p></div></body></html>";
    }

    // —— OpenAPI import (Fase 4) ——

    @SuppressWarnings("unchecked")
    private void openApiImport(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        if (body == null) {
            ctx.status(400).json(Map.of("error", "Corpo inválido."));
            return;
        }
        String specUrl = String.valueOf(body.get("specUrl") == null ? "" : body.get("specUrl"));
        String specText = String.valueOf(body.get("specText") == null ? "" : body.get("specText"));
        String specFile = String.valueOf(body.get("specFile") == null ? "" : body.get("specFile"));
        String baseUrl = String.valueOf(body.get("baseUrl") == null ? "" : body.get("baseUrl"));
        try {
            OpenApiImporter importer = new OpenApiImporter();
            OpenApiImporter.Result result;
            if (!specText.isBlank()) {
                Map<String, Object> doc = importer.parseForTest(specText);
                result = importer.importFrom(doc, baseUrl);
            } else if (!specFile.isBlank()) {
                result = importer.importFrom(specFile, baseUrl, OpenApiImporter.Input.FILE);
            } else if (!specUrl.isBlank()) {
                result = importer.importFrom(specUrl, baseUrl, OpenApiImporter.Input.URL);
            } else {
                ctx.status(400).json(Map.of("error", "Informe specUrl, specFile ou specText."));
                return;
            }
            List<Map<String, Object>> drafts = new ArrayList<>();
            for (OpenApiImporter.Draft d : result.drafts()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", d.name());
                m.put("method", d.method());
                m.put("url", d.url());
                m.put("headers", d.headers());
                m.put("body", d.body());
                m.put("authType", d.authType());
                m.put("auth", d.auth());
                m.put("notes", d.notes());
                m.put("pathKey", d.pathKey());
                drafts.add(m);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("drafts", drafts);
            out.put("meta", result.meta());
            ctx.json(out);
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            ctx.status(500).json(Map.of("error", "Falha ao importar OpenAPI: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())));
        }
    }

    private void importCurl(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        Object curl = body == null ? null : body.get("curl");
        if (curl == null || curl.toString().isBlank()) {
            ctx.status(400).json(Map.of("error", "Cole um comando curl."));
            return;
        }
        try {
            CurlParser.Draft d = CurlParser.parse(curl.toString());
            List<Map<String, Object>> headers = new ArrayList<>();
            d.headers().forEach((k, v) -> {
                Map<String, Object> h = new LinkedHashMap<>();
                h.put("name", k);
                h.put("value", v);
                h.put("enabled", true);
                headers.add(h);
            });
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("method", d.method());
            out.put("url", d.url());
            out.put("headers", headers);
            out.put("body", d.body());
            ctx.json(out);
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage()));
        }
    }

    private static String str(Object o, String d) {
        return o == null ? d : String.valueOf(o);
    }

    public static final class SendIn {
        public String method;
        public String url;
        public List<HeaderIn> headers;
        public String body;
        public Boolean followRedirects;
        public Integer timeoutSeconds;
        public Boolean mapWindowsHost;
        public Long maxBytes;
        /** Keys whose values are in the OS keychain (Fase 2). */
        public List<String> secretKeys;
        /** Connection id for OAuth2 bearer injection (Fase 3). */
        public String oauthConnectionId;
    }

    public static final class HeaderIn {
        public String name;
        public String value;
        public Boolean enabled;
    }
}
