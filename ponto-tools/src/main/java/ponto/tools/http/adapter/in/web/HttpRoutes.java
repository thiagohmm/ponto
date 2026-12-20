package ponto.tools.http.adapter.in.web;

import io.javalin.Javalin;
import io.javalin.http.Context;
import ponto.tools.http.application.port.in.HttpToolScope;
import ponto.tools.http.application.port.in.ManageMonitorsUseCase;
import ponto.tools.http.application.port.in.MonitorNotFoundException;
import ponto.tools.http.application.port.in.RunCollectionUseCase;
import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.domain.CurlParser;
import ponto.tools.http.domain.HttpModels;

import java.util.*;

/** REST API for the local HTTP client — depends exclusively on HttpToolScope inbound ports. */
public final class HttpRoutes {
    private final HttpToolScope scope;

    public HttpRoutes(HttpToolScope scope) {
        this.scope = scope;
    }

    public void register(Javalin app) {
        app.post("/api/send", this::send);
        app.post("/api/send/cancel", this::cancelSend);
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
        app.post("/api/oauth/cc", this::oauthClientCredentials);
        app.post("/api/oauth/discover", this::oauthDiscover);
        app.get("/api/oauth/status", this::oauthStatus);
        app.post("/api/oauth/refresh", this::oauthRefresh);
        app.post("/api/oauth/disconnect", this::oauthDisconnect);
        app.post("/api/openapi/import", this::openApiImport);
        app.post("/api/runner/run", this::runnerRun);
        app.post("/api/runner/cancel", this::runnerCancel);
        app.get("/api/runner/state", this::runnerState);
        app.sse("/api/runner/progress", this::runnerProgress);
        app.get("/api/monitors", this::monitorsList);
        app.post("/api/monitors", this::monitorsCreate);
        app.get("/api/monitors/{id}", this::monitorsGet);
        app.put("/api/monitors/{id}", this::monitorsUpdate);
        app.delete("/api/monitors/{id}", this::monitorsDelete);
        app.post("/api/monitors/{id}/pause", this::monitorsPause);
        app.post("/api/monitors/{id}/resume", this::monitorsResume);
        app.post("/api/monitors/{id}/run", this::monitorsRun);
        app.get("/api/monitors/{id}/history", this::monitorsHistory);
        app.get("/api/monitors/{id}/incidents", this::monitorsIncidents);
        app.get("/api/health", ctx -> ctx.json(Map.of("ok", true)));
    }

    public void registerCallback(Javalin app) {
        app.get("/oauth/callback", this::oauthCallback);
    }

    private void keychainStatus(Context ctx) {
        ctx.json(Map.of("available", scope.manageKeychainSecret().available()));
    }

    @SuppressWarnings("unchecked")
    private void keychainSet(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        String account = body == null ? null : String.valueOf(body.get("account"));
        Object secret = body == null ? null : body.get("secret");
        if (account == null || account.isBlank()) { ctx.status(400).json(Map.of("error", "account obrigatório.")); return; }
        if (secret == null || secret.toString().isEmpty()) { ctx.status(400).json(Map.of("error", "secret obrigatório.")); return; }
        if (!scope.manageKeychainSecret().available()) { ctx.status(400).json(Map.of("error", "Keychain não disponível neste computador.")); return; }
        try {
            scope.manageKeychainSecret().put(account.trim(), secret.toString());
            ctx.json(Map.of("ok", true));
        } catch (Exception e) {
            ctx.status(500).json(Map.of("error", e.getMessage() == null ? "Falha ao gravar no keychain." : e.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    private void keychainDelete(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        String account = body == null ? null : String.valueOf(body.get("account"));
        if (account == null || account.isBlank()) { ctx.status(400).json(Map.of("error", "account obrigatório.")); return; }
        if (!scope.manageKeychainSecret().available()) { ctx.status(400).json(Map.of("error", "Keychain não disponível neste computador.")); return; }
        try {
            scope.manageKeychainSecret().delete(account.trim());
            ctx.json(Map.of("ok", true));
        } catch (Exception e) {
            ctx.status(500).json(Map.of("error", e.getMessage() == null ? "Falha ao apagar do keychain." : e.getMessage()));
        }
    }

    private void getKeepScreenOn(Context ctx) {
        ctx.json(scope.manageKeepScreenOn().status());
    }

    private void putKeepScreenOn(Context ctx) {
        Map<String, Object> cur = scope.manageKeepScreenOn().status();
        if (!Boolean.TRUE.equals(cur.get("supported"))) {
            ctx.status(400).json(Map.of("error", "Recurso indisponível neste computador (PowerShell ausente)."));
            return;
        }
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        boolean enabled = body != null && Boolean.TRUE.equals(body.get("enabled"));
        // Activation can take seconds (helper compile/startup): never block the request.
        Thread t = new Thread(() -> scope.manageKeepScreenOn().setEnabled(enabled), "keep-screen-on-toggle");
        t.setDaemon(true);
        t.start();
        Map<String, Object> out = new LinkedHashMap<>(cur);
        out.put("enabled", enabled);
        out.put("active", enabled ? Boolean.TRUE.equals(cur.get("active")) || Boolean.TRUE.equals(cur.get("starting")) : false);
        ctx.json(out);
    }

    private void getCollection(Context ctx) {
        try { ctx.json(scope.getCollection().execute()); }
        catch (Exception e) { ctx.status(500).json(Map.of("error", e.getMessage() == null ? "Falha ao ler collection." : e.getMessage())); }
    }

    @SuppressWarnings("unchecked")
    private void putCollection(Context ctx) {
        try {
            Map<String, Object> body = ctx.bodyAsClass(Map.class);
            if (body == null) { ctx.status(400).json(Map.of("error", "Corpo inválido.")); return; }
            // Local save is the source of truth: answer immediately and push to the
            // remote in the background so an unreachable server never blocks the UI.
            Map<String, Object> saved = scope.saveCollection().execute(body);
            scope.manageRemoteSync().schedulePush(saved);
            saved.put("synced", "scheduled");
            ctx.json(saved);
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            ctx.status(500).json(Map.of("error", e.getMessage() == null ? "Falha ao gravar collection." : e.getMessage()));
        }
    }

    private void getRemote(Context ctx) {
        HttpModels.RemoteConfig cfg = scope.manageRemoteSync().getConfig();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("url", cfg.url());
        out.put("user", cfg.user());
        out.put("password", cfg.password().isEmpty() ? "" : "********");
        out.put("hasPassword", !cfg.password().isEmpty());
        out.put("companyId", cfg.companyId());
        out.put("enabled", cfg.enabled());
        out.put("configured", scope.manageRemoteSync().isConfigured(cfg));
        out.put("configPath", scope.manageRemoteSync().configPath());
        HttpModels.SyncState sync = scope.manageRemoteSync().syncState();
        out.put("lastSyncOk", sync.ok());
        out.put("lastSyncAt", sync.at() == null ? "" : sync.at());
        out.put("lastSyncError", sync.error() == null ? "" : sync.error());
        out.put("syncRunning", sync.running());
        out.put("retryInSeconds", sync.retryInSeconds());
        ctx.json(out);
    }

    @SuppressWarnings("unchecked")
    private void putRemote(Context ctx) {
        try {
            Map<String, Object> body = ctx.bodyAsClass(Map.class);
            if (body == null) { ctx.status(400).json(Map.of("error", "Corpo inválido.")); return; }
            HttpModels.RemoteConfig cur = scope.manageRemoteSync().getConfig();
            String url = str(body.get("url"), cur.url());
            String user = str(body.get("user"), cur.user());
            String password = str(body.get("password"), cur.password());
            if ("********".equals(password)) password = cur.password();
            int companyId = body.get("companyId") instanceof Number n ? n.intValue() : cur.companyId();
            boolean enabled = body.get("enabled") == null ? cur.enabled() : Boolean.TRUE.equals(body.get("enabled"));
            HttpModels.RemoteConfig saved = scope.manageRemoteSync().saveConfig(new HttpModels.RemoteConfig(url, user, password, companyId, enabled));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("url", saved.url());
            out.put("user", saved.user());
            out.put("hasPassword", !saved.password().isEmpty());
            out.put("companyId", saved.companyId());
            out.put("enabled", saved.enabled());
            out.put("configured", scope.manageRemoteSync().isConfigured(saved));
            out.put("ok", true);
            ctx.json(out);
        } catch (Exception e) {
            ctx.status(400).json(Map.of("error", e.getMessage() == null ? "Falha ao salvar." : e.getMessage()));
        }
    }

    private void pullRemote(Context ctx) {
        try {
            HttpModels.RemoteConfig cfg = scope.manageRemoteSync().getConfig();
            if (!scope.manageRemoteSync().isConfigured(cfg)) {
                ctx.status(400).json(Map.of("error", "Configure URL, usuário e senha do Ponto (aba Sync)."));
                return;
            }
            Map<String, Object> remoteData = scope.manageRemoteSync().pull();
            Map<String, Object> saved = scope.saveCollection().execute(remoteData);
            saved.put("synced", true);
            saved.put("source", "remote");
            ctx.json(saved);
        } catch (Exception e) {
            ctx.status(502).json(Map.of("error", e.getMessage() == null ? "Falha no pull." : e.getMessage()));
        }
    }

    private void pushRemote(Context ctx) {
        try {
            HttpModels.RemoteConfig cfg = scope.manageRemoteSync().getConfig();
            if (!scope.manageRemoteSync().isConfigured(cfg)) {
                ctx.status(400).json(Map.of("error", "Configure URL, usuário e senha do Ponto (aba Sync)."));
                return;
            }
            Map<String, Object> local = scope.getCollection().execute();
            Map<String, Object> pushed = scope.manageRemoteSync().push(local);
            pushed.put("synced", true);
            ctx.json(pushed);
        } catch (Exception e) {
            ctx.status(502).json(Map.of("error", e.getMessage() == null ? "Falha no push." : e.getMessage()));
        }
    }

    private void send(Context ctx) {
        SendIn in = ctx.bodyAsClass(SendIn.class);
        if (in == null) { ctx.status(400).json(Map.of("error", "Corpo inválido.")); return; }
        List<HttpModels.Header> headers = new ArrayList<>();
        if (in.headers != null) {
            for (HeaderIn h : in.headers) {
                if (h == null || h.name == null || h.name.isBlank()) continue;
                if (h.enabled != null && !h.enabled) continue;
                headers.add(new HttpModels.Header(h.name, h.value == null ? "" : h.value));
            }
        }
        try {
            long maxBytes = in.maxBytes == null ? scope.sendHttpRequest().defaultMaxBytes() : in.maxBytes;
            List<HttpModels.Extract> extracts = new ArrayList<>();
            if (in.extracts != null) {
                for (ExtractIn e : in.extracts) {
                    if (e == null || e.var == null || e.var.isBlank()) continue;
                    extracts.add(new HttpModels.Extract(e.var, e.kind, e.path, e.enabled));
                }
            }
            SendHttpRequestUseCase.SendResult sr = scope.sendHttpRequest().execute(new SendHttpRequestUseCase.SendCommand(
                    in.method, in.url, headers, in.body,
                    in.followRedirects == null || in.followRedirects,
                    in.timeoutSeconds == null ? 30 : in.timeoutSeconds,
                    maxBytes, Boolean.TRUE.equals(in.mapWindowsHost),
                    in.secretKeys, in.oauthConnectionId,
                    in.requestId == null || in.requestId.isBlank() ? null : in.requestId,
                    extracts, toTls(in.tls), toProxy(in.proxy), toAws(in.aws),
                    in.cookieJar == null || in.cookieJar.isBlank() ? null : in.cookieJar,
                    toFiles(in.files), in.saveTo == null || in.saveTo.isBlank() ? null : in.saveTo));
            HttpModels.HttpResponse res = sr.response();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", res.status());
            out.put("statusText", res.statusText());
            out.put("elapsedMs", res.elapsedMs());
            out.put("contentType", res.contentType());
            out.put("body", res.body());
            out.put("bodyBase64", res.bodyBase64());
            out.put("bodyBytes", res.bodyBytes());
            if (res.savedTo() != null) out.put("savedTo", res.savedTo());
            out.put("error", res.error());
            out.put("url", sr.resolvedUrl());
            if (res.truncated()) {
                out.put("truncated", true);
                out.put("truncatedBytes", res.truncatedBytes());
                out.put("maxBytes", sr.maxBytes());
            }
            if (sr.mappedFrom() != null) out.put("mappedFrom", sr.mappedFrom());
            List<Map<String, String>> hs = new ArrayList<>();
            for (HttpModels.Header h : res.headers()) {
                hs.add(Map.of("name", h.name(), "value", h.value() == null ? "" : h.value()));
            }
            out.put("headers", hs);
            if (sr.oauthJwtHeader() != null || sr.oauthJwtPayload() != null) {
                out.put("oauth", Map.of(
                        "header", sr.oauthJwtHeader() == null ? Map.of() : sr.oauthJwtHeader(),
                        "payload", sr.oauthJwtPayload() == null ? Map.of() : sr.oauthJwtPayload()));
            }
            if (sr.extracted() != null && !sr.extracted().isEmpty()) {
                out.put("extracted", sr.extracted());
            }
            ctx.json(out);
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    private void cancelSend(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        String requestId = body == null ? null : String.valueOf(body.get("requestId"));
        boolean cancelled = requestId != null && !"null".equals(requestId) && !requestId.isBlank()
                && scope.sendHttpRequest().cancel(requestId);
        ctx.json(Map.of("ok", cancelled));
    }

    // —— Collection Runner (Fase 3) ——

    @SuppressWarnings("unchecked")
    private void runnerRun(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        String folderId = body == null ? null : (body.get("folderId") == null ? null : String.valueOf(body.get("folderId")));
        String environmentId = body == null ? null : (body.get("environmentId") == null ? null : String.valueOf(body.get("environmentId")));
        long delayMs = body != null && body.get("delayMs") instanceof Number n ? n.longValue() : 0;
        boolean stopOnFailure = body != null && Boolean.TRUE.equals(body.get("stopOnFailure"));
        try {
            scope.runCollection().start(new ponto.tools.http.application.port.in.RunCollectionUseCase.StartCommand(
                    folderId, environmentId, delayMs, stopOnFailure));
            ctx.json(Map.of("ok", true));
        } catch (IllegalArgumentException e) {
            ctx.status(409).json(Map.of("error", e.getMessage() == null ? "Run em andamento." : e.getMessage()));
        }
    }

    private void runnerCancel(Context ctx) {
        boolean ok = scope.runCollection().cancel();
        ctx.json(Map.of("ok", ok));
    }

    private void runnerState(Context ctx) {
        ctx.json(runnerStateAsMap(scope.runCollection().state()));
    }

    private void runnerProgress(io.javalin.http.sse.SseClient client) {
        try {
            while (!client.terminated()) {
                RunCollectionUseCase.RunState st = scope.runCollection().state();
                client.sendEvent("progress", runnerStateAsMap(st));
                if (!st.running()) {
                    client.close();
                    return;
                }
                Thread.sleep(300);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) { /* client disconnected */ }
    }

    private static Map<String, Object> runnerStateAsMap(RunCollectionUseCase.RunState st) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("running", st.running());
        out.put("folderId", st.folderId());
        out.put("folderName", st.folderName());
        out.put("total", st.total());
        out.put("index", st.index());
        out.put("error", st.error());
        List<Map<String, Object>> items = new ArrayList<>();
        for (RunCollectionUseCase.ItemResult r : st.results()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("itemId", r.itemId());
            m.put("name", r.name());
            m.put("status", r.status());
            m.put("elapsedMs", r.elapsedMs());
            m.put("error", r.error());
            m.put("requestSummary", r.requestSummary());
            List<Map<String, Object>> tests = new ArrayList<>();
            for (ponto.tools.http.domain.DeclarativeTests.TestResult t : r.tests()) {
                if (!t.enabled()) continue;
                Map<String, Object> tm = new LinkedHashMap<>();
                tm.put("target", t.target());
                tm.put("op", t.op());
                tm.put("expected", t.expected());
                tm.put("header", t.header());
                tm.put("path", t.path());
                tm.put("pass", t.pass());
                tm.put("detail", t.detail());
                tests.add(tm);
            }
            m.put("tests", tests);
            m.put("extracted", r.extracted());
            items.add(m);
        }
        out.put("results", items);
        long total = st.results().stream()
                .flatMap(r -> r.tests().stream()).filter(ponto.tools.http.domain.DeclarativeTests.TestResult::enabled).count();
        long passed = st.results().stream()
                .flatMap(r -> r.tests().stream()).filter(t -> t.enabled() && Boolean.TRUE.equals(t.pass())).count();
        out.put("testsTotal", total);
        out.put("testsPassed", passed);
        return out;
    }

    @SuppressWarnings("unchecked")
    private void oauthStart(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        Map<String, Object> config = new HashMap<>();
        if (body != null) body.forEach((k, v) -> { if (k != null) config.put(String.valueOf(k), v); });
        String connectionId = String.valueOf(config.get("connectionId") == null ? "" : config.get("connectionId"));
        if (connectionId.isBlank()) { ctx.status(400).json(Map.of("error", "connectionId obrigatório.")); return; }
        if (config.get("redirectUri") == null || String.valueOf(config.get("redirectUri")).isBlank()) {
            ctx.status(400).json(Map.of("error", "redirectUri obrigatório."));
            return;
        }
        try {
            String authorizeUrl = scope.manageOAuth2().start(config);
            scope.manageOAuth2().rememberConnection(connectionId,
                    str(config.get("tokenUrl"), ""), str(config.get("clientId"), ""), str(config.get("clientSecret"), ""));
            ctx.json(Map.of("ok", true, "authorizeUrl", authorizeUrl, "connectionId", connectionId));
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage()));
        }
    }

    private void oauthClientCredentials(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        Map<String, Object> config = new HashMap<>();
        if (body != null) body.forEach((k, v) -> { if (k != null) config.put(String.valueOf(k), v); });
        try {
            ctx.json(scope.manageOAuth2().clientCredentials(config));
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            ctx.status(502).json(Map.of("error", e.getMessage() == null ? "Falha no client_credentials." : e.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    private void oauthDiscover(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        String issuer = body == null ? null : (body.get("issuer") == null ? null : String.valueOf(body.get("issuer")));
        try {
            ctx.json(scope.manageOAuth2().discover(issuer));
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            ctx.status(502).json(Map.of("error", e.getMessage() == null ? "Falha no discovery." : e.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    private void oauthStatus(Context ctx) {
        String connectionId = ctx.queryParam("connectionId");
        if (connectionId == null || connectionId.isBlank()) { ctx.status(400).json(Map.of("error", "connectionId obrigatório.")); return; }
        boolean connected = scope.manageOAuth2().connected(connectionId);
        String token = connected ? scope.manageOAuth2().accessToken(connectionId) : null;
        Map<String, Object> jwt = token == null ? null : scope.manageOAuth2().jwtPayload(token);
        Map<String, Object> hdr = token == null ? null : scope.manageOAuth2().jwtHeader(token);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("connected", connected);
        out.put("jwt", jwt == null ? Map.of() : jwt);
        out.put("jwtHeader", hdr == null ? Map.of() : hdr);
        out.put("jwtUsable", token != null && scope.manageOAuth2().jwtUsable(token));
        ctx.json(out);
    }

    @SuppressWarnings("unchecked")
    private void oauthRefresh(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        String connectionId = body == null ? null : String.valueOf(body.get("connectionId"));
        if (connectionId == null || connectionId.isBlank()) { ctx.status(400).json(Map.of("error", "connectionId obrigatório.")); return; }
        try {
            String token = scope.manageOAuth2().refresh(connectionId);
            Map<String, Object> jwt = token == null ? null : scope.manageOAuth2().jwtPayload(token);
            ctx.json(Map.of("ok", true, "connected", token != null, "jwt", jwt == null ? Map.of() : jwt));
        } catch (Exception e) {
            ctx.status(400).json(Map.of("error", e.getMessage() == null ? "Falha ao renovar." : e.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    private void oauthDisconnect(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        String connectionId = body == null ? null : String.valueOf(body.get("connectionId"));
        if (connectionId == null || connectionId.isBlank()) { ctx.status(400).json(Map.of("error", "connectionId obrigatório.")); return; }
        scope.manageOAuth2().disconnect(connectionId);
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
            scope.manageOAuth2().callback(code, state);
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

    @SuppressWarnings("unchecked")
    private void openApiImport(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        if (body == null) { ctx.status(400).json(Map.of("error", "Corpo inválido.")); return; }
        String specUrl = String.valueOf(body.get("specUrl") == null ? "" : body.get("specUrl"));
        String specText = String.valueOf(body.get("specText") == null ? "" : body.get("specText"));
        String specFile = String.valueOf(body.get("specFile") == null ? "" : body.get("specFile"));
        String baseUrl = String.valueOf(body.get("baseUrl") == null ? "" : body.get("baseUrl"));
        try {
            HttpModels.OpenApiResult result;
            if (!specText.isBlank()) {
                result = scope.importOpenApi().execute(specText, baseUrl, HttpModels.OpenApiInput.TEXT);
            } else if (!specFile.isBlank()) {
                result = scope.importOpenApi().execute(specFile, baseUrl, HttpModels.OpenApiInput.FILE);
            } else if (!specUrl.isBlank()) {
                result = scope.importOpenApi().execute(specUrl, baseUrl, HttpModels.OpenApiInput.URL);
            } else {
                ctx.status(400).json(Map.of("error", "Informe specUrl, specFile ou specText."));
                return;
            }
            List<Map<String, Object>> drafts = new ArrayList<>();
            for (HttpModels.OpenApiDraft d : result.drafts()) {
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
        } catch (Exception e) {
            ctx.status(400).json(Map.of("error", e.getMessage() == null ? "Falha ao importar OpenAPI." : e.getMessage()));
        }
    }

    private void importCurl(Context ctx) {
        CurlIn in = ctx.bodyAsClass(CurlIn.class);
        if (in == null || in.curl == null || in.curl.isBlank()) {
            ctx.status(400).json(Map.of("error", "Cole um comando curl."));
            return;
        }
        try {
            CurlParser.Draft d = scope.importCurl().execute(in.curl);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("method", d.method());
            out.put("url", d.url());
            out.put("body", d.body());
            List<Map<String, Object>> hs = new ArrayList<>();
            for (var e : d.headers().entrySet()) {
                Map<String, Object> hm = new LinkedHashMap<>();
                hm.put("name", e.getKey());
                hm.put("value", e.getValue());
                hm.put("enabled", true);
                hs.add(hm);
            }
            out.put("headers", hs);
            ctx.json(out);
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage()));
        }
    }

    private static HttpModels.HttpExecutorTls toTls(TlsIn t) {
        if (t == null) return null;
        boolean has = notBlank(t.trustStorePath) || notBlank(t.keyStorePath) || Boolean.TRUE.equals(t.allowAllCertificates);
        if (!has) return null;
        return new HttpModels.HttpExecutorTls(t.trustStorePath, t.trustStorePassword,
                t.keyStorePath, t.keyStorePassword, Boolean.TRUE.equals(t.allowAllCertificates));
    }

    private static HttpModels.HttpExecutorProxy toProxy(ProxyIn p) {
        if (p == null || p.host == null || p.host.isBlank()) return null;
        return new HttpModels.HttpExecutorProxy(p.host, p.port == null ? 0 : p.port, p.username, p.password);
    }

    private static HttpModels.HttpExecutorAws toAws(AwsIn a) {
        if (a == null || a.accessKeyId == null || a.accessKeyId.isBlank()
                || a.secretAccessKey == null || a.secretAccessKey.isBlank()) return null;
        return new HttpModels.HttpExecutorAws(a.accessKeyId, a.secretAccessKey,
                a.sessionToken, a.region, a.service);
    }

    /** Same cap as response bodies (HttpExecutor.MAX_ALLOWED_BYTES). */
    private static final long MAX_UPLOAD_BYTES = 64L * 1024 * 1024;

    /** Validates the multipart file list (Fase 6) — same 64 MB cap as responses. */
    private static List<HttpModels.FilePart> toFiles(List<FileIn> files) {
        if (files == null || files.isEmpty()) return null;
        long total = 0;
        List<HttpModels.FilePart> out = new ArrayList<>();
        for (FileIn f : files) {
            if (f == null || f.base64 == null || f.base64.isBlank()) continue;
            long size = (long) f.base64.length() * 3L / 4L;
            total += size;
            if (total > MAX_UPLOAD_BYTES) {
                throw new IllegalArgumentException("Upload excede o limite de "
                        + (MAX_UPLOAD_BYTES / (1024 * 1024)) + " MB.");
            }
            out.add(new HttpModels.FilePart(
                    f.name == null || f.name.isBlank() ? "file" : f.name,
                    f.filename, f.contentType, f.base64));
        }
        return out.isEmpty() ? null : out;
    }

    // —— Availability monitors ——

    private void monitorsList(Context ctx) {
        ctx.json(scope.getMonitors().list());
    }

    private void monitorsGet(Context ctx) {
        withMonitorErrors(ctx, () -> ctx.json(scope.getMonitors().get(ctx.pathParam("id"))));
    }

    @SuppressWarnings("unchecked")
    private void monitorsCreate(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        if (body == null) { ctx.status(400).json(Map.of("error", "Corpo inválido.")); return; }
        try {
            ctx.json(scope.manageMonitors().create(toMonitorInput(body)));
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage() == null ? "Dados inválidos." : e.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    private void monitorsUpdate(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        if (body == null) { ctx.status(400).json(Map.of("error", "Corpo inválido.")); return; }
        withMonitorErrors(ctx, () -> ctx.json(scope.manageMonitors().update(ctx.pathParam("id"), toMonitorInput(body))));
    }

    private void monitorsDelete(Context ctx) {
        withMonitorErrors(ctx, () -> { scope.manageMonitors().delete(ctx.pathParam("id")); ctx.json(Map.of("ok", true)); });
    }

    private void monitorsPause(Context ctx) {
        withMonitorErrors(ctx, () -> { scope.manageMonitors().pause(ctx.pathParam("id")); ctx.json(Map.of("ok", true)); });
    }

    private void monitorsResume(Context ctx) {
        withMonitorErrors(ctx, () -> { scope.manageMonitors().resume(ctx.pathParam("id")); ctx.json(Map.of("ok", true)); });
    }

    private void monitorsRun(Context ctx) {
        withMonitorErrors(ctx, () -> { scope.manageMonitors().runNow(ctx.pathParam("id")); ctx.json(Map.of("ok", true, "queued", true)); });
    }

    private void monitorsHistory(Context ctx) {
        int limit = ctx.queryParam("limit") == null ? 100 : parseIntOr(ctx.queryParam("limit"), 100);
        withMonitorErrors(ctx, () -> ctx.json(scope.getMonitors().history(ctx.pathParam("id"), limit)));
    }

    private void monitorsIncidents(Context ctx) {
        withMonitorErrors(ctx, () -> ctx.json(scope.getMonitors().incidents(ctx.pathParam("id"))));
    }

    private void withMonitorErrors(Context ctx, Runnable action) {
        try {
            action.run();
        } catch (MonitorNotFoundException e) {
            ctx.status(404).json(Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage() == null ? "Dados inválidos." : e.getMessage()));
        } catch (IllegalStateException e) {
            ctx.status(409).json(Map.of("error", e.getMessage() == null ? "Conflito." : e.getMessage()));
        }
    }

    private static int parseIntOr(String s, int d) {
        try {
            return Integer.parseInt(s.trim());
        } catch (RuntimeException e) {
            return d;
        }
    }

    @SuppressWarnings("unchecked")
    private static ManageMonitorsUseCase.MonitorInput toMonitorInput(Map<?, ?> body) {
        Map<String, Object> request = null;
        if (body.get("request") instanceof Map<?, ?> rm) {
            request = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : rm.entrySet()) {
                if (e.getKey() != null) request.put(String.valueOf(e.getKey()), e.getValue());
            }
        }
        return new ManageMonitorsUseCase.MonitorInput(
                body.get("name") == null ? null : String.valueOf(body.get("name")),
                body.get("sourceItemId") == null ? null : String.valueOf(body.get("sourceItemId")),
                request,
                body.get("intervalSeconds") instanceof Number n ? n.intValue() : null,
                body.get("timeoutSeconds") instanceof Number n ? n.intValue() : null,
                body.get("expectedStatus") instanceof Number n ? n.intValue() : null,
                body.get("maxResponseMs") instanceof Number n ? n.longValue() : null,
                body.get("failureThreshold") instanceof Number n ? n.intValue() : null,
                body.get("jsonPath") == null ? null : String.valueOf(body.get("jsonPath")),
                body.get("jsonExpect") == null ? null : String.valueOf(body.get("jsonExpect")));
    }

    private static boolean notBlank(String s) { return s != null && !s.isBlank(); }

    private static String str(Object v, String fallback) {
        return v == null ? (fallback == null ? "" : fallback) : String.valueOf(v);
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
        public List<String> secretKeys;
        public String oauthConnectionId;
        public String requestId;
        public List<ExtractIn> extracts;
        public TlsIn tls;
        public ProxyIn proxy;
        public AwsIn aws;
        public String cookieJar;
        public List<FileIn> files;
        public String saveTo;
    }

    public static final class FileIn {
        public String name;
        public String filename;
        public String contentType;
        public String base64;
    }

    public static final class AwsIn {
        public String accessKeyId;
        public String secretAccessKey;
        public String sessionToken;
        public String region;
        public String service;
    }

    public static final class TlsIn {
        public String trustStorePath;
        public String trustStorePassword;
        public String keyStorePath;
        public String keyStorePassword;
        public Boolean allowAllCertificates;
    }

    public static final class ProxyIn {
        public String host;
        public Integer port;
        public String username;
        public String password;
    }

    public static final class ExtractIn {
        public String var;
        public String kind;
        public String path;
        public Boolean enabled;
    }

    public static final class HeaderIn {
        public String name;
        public String value;
        public Boolean enabled;
    }

    public static final class CurlIn {
        public String curl;
    }
}
