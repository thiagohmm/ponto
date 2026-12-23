package ponto.adapter.in.web;

import ponto.domain.exception.Bad;
import ponto.domain.exception.NeedConfirm;
import ponto.domain.exception.Problema;
import ponto.Ver;
import ponto.domain.model.company.Company;
import ponto.application.port.in.CompanyScope;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.staticfiles.Location;
import java.util.LinkedHashMap;
import java.util.Map;

/** HTTP API + static React build. Same CompanyScope as the terminal menu. */
public final class Web {

    private static final String CSP = "default-src 'self'; script-src 'self'; "
            + "style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self'; "
            + "connect-src 'self'; worker-src 'self'; manifest-src 'self'; frame-src blob:; "
            + "object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'";

    private final CompanyScope svc;
    private final int port;
    private final Auth auth;

    public Web(CompanyScope svc, int port) { this(svc, port, Auth.fromEnv()); }

    public Web(CompanyScope svc, int port, Auth auth) {
        this.svc = svc;
        this.port = port;
        this.auth = auth;
    }

    public Javalin application() {
        Javalin app = Javalin.create(cfg -> {
            cfg.showJavalinBanner = false;
            cfg.http.maxRequestSize = Math.max(svc.getStorageStatus().maxUploadBytes(), svc.getStorageStatus().maxDocumentBytes()) + 1024 * 1024;
            cfg.jsonMapper(new Json3());
            // Single-user Raspberry Pi 4B: bounded small thread pool avoids Jetty's 200-thread default stack footprint.
            var pool = new org.eclipse.jetty.util.thread.QueuedThreadPool(16, 2, 60_000);
            pool.setName("ponto-http");
            cfg.jetty.threadPool = pool;
            cfg.jetty.modifyHttpConfiguration(httpConfig -> httpConfig.setSendServerVersion(false));
            if (Web.class.getResource("/public/index.html") != null) {
                // assets com hash no nome: o navegador guarda para sempre, sem
                // revalidar (o build novo = nome novo). A casca nunca é cacheada.
                cfg.staticFiles.add(s -> {
                    s.hostedPath = "/assets";
                    s.directory = "/public/assets";
                    s.location = Location.CLASSPATH;
                    s.headers = Map.of("Cache-Control", "public, max-age=31536000, immutable");
                });
                cfg.staticFiles.add(s -> {
                    s.hostedPath = "/";
                    s.directory = "/public";
                    s.location = Location.CLASSPATH;
                    s.headers = Map.of("Cache-Control", "no-store");
                    s.mimeTypes.add("application/manifest+json", "webmanifest");
                });
                cfg.spaRoot.addFile("/", "/public/index.html", Location.CLASSPATH);
            }
        });

        app.before(ctx -> {
            ctx.attribute("requestId", java.util.UUID.randomUUID().toString());
            ctx.header("X-Request-ID", ctx.attribute("requestId"));
            ctx.header("X-Content-Type-Options", "nosniff");
            ctx.header("X-Frame-Options", "DENY");
            ctx.header("Referrer-Policy", "no-referrer");
            ctx.header("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
            ctx.header("Content-Security-Policy", CSP);
            ctx.header("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
            if (!ctx.path().startsWith("/api/")) return;
            ctx.header("Cache-Control", "no-store");
            if (ctx.path().equals("/api/health")) return;
            if (ctx.path().equals("/api/login") && ctx.method() == io.javalin.http.HandlerType.POST) return;
            if (auth != null) auth.require(ctx);
            if (ctx.path().equals("/api/me") || ctx.path().equals("/api/logout")) return;
            String raw = ctx.queryParam("companyId");
            boolean catalog = ctx.path().equals("/api/companies") && ctx.method() == io.javalin.http.HandlerType.GET;
            boolean taxonomy = ctx.path().equals("/api/just-categories");
            if ((raw == null || raw.isBlank()) && (catalog || taxonomy)) { ctx.attribute("service", svc); return; }
            if (raw == null || raw.isBlank()) throw new Bad("Selecione uma empresa e atualize a página (companyId obrigatório).");
            int id;
            try { id = Integer.parseInt(raw); if (id < 1) throw new NumberFormatException(); }
            catch (NumberFormatException e) { throw new Bad("companyId inválido"); }
            ctx.attribute("service", svc.forCompany(id));
        });
        app.after(ctx -> {
            // /assets tem o seu próprio Cache-Control (imutável, ver acima);
            // o resto -- API, casca, sw.js -- nunca é cacheado
            if (!ctx.path().startsWith("/assets/")) ctx.header("Cache-Control", "no-store");
        });
        gzip(app);
        app.exception(NeedConfirm.class, (e, ctx) -> ctx.status(409).json(Map.of(
                "need", e.code, "message", e.getMessage(), "requestId", requestId(ctx))));
        app.exception(ponto.domain.exception.Conflict.class, (e, ctx) -> error(ctx, 409, e.getMessage()));
        app.exception(ponto.domain.exception.NotFound.class, (e, ctx) -> error(ctx, 404, e.getMessage()));
        app.exception(ponto.domain.exception.StorageFailure.class, (e, ctx) -> error(ctx, 503, e.getMessage()));
        // 423 Locked with `need`: the vault has no verifier yet. The SPA reads `need`
        // for midnight and overlap already, so this is the same conversation.
        app.exception(ponto.domain.exception.VaultSealed.class, (e, ctx) -> ctx.status(423).json(Map.of(
                "need", e.need, "error", e.getMessage(), "requestId", requestId(ctx))));
        app.exception(Bad.class, (e, ctx) -> error(ctx, 400, e.getMessage()));
        app.exception(io.javalin.validation.ValidationException.class, (e, ctx) -> error(ctx, 400, "Requisição inválida."));
        app.exception(io.javalin.http.HttpResponseException.class, (e, ctx) -> error(ctx, e.getStatus(), e.getMessage()));
        app.exception(Problema.class, (e, ctx) -> {
            System.err.println("request=" + requestId(ctx) + " " + e.getMessage());
            error(ctx, 400, "Não foi possível concluir a operação.");
        });
        app.exception(Exception.class, (e, ctx) -> {
            System.err.println("request=" + requestId(ctx) + " " + ctx.method() + " " + ctx.path());
            e.printStackTrace(System.err);
            error(ctx, 500, "Erro interno. Tente novamente e informe o identificador da requisição se persistir.");
        });
        app.get("/api/health", ctx -> {
            boolean db = svc.getHealth().healthy();
            ctx.status(db ? 200 : 503).json(Map.of("status", db ? "ok" : "error", "database", db,
                    "storage", !svc.getStorageStatus().configured() ? "disabled" : svc.getStorageStatus().storageUp() ? "ok" : "unavailable",
                    "pendingObjects", svc.getStorageStatus().pending(), "version", Ver.N,
                    "auth", auth != null));
        });
        app.post("/api/login", ctx -> {
            if (auth == null) { ctx.json(Map.of("ok", true, "user", "open")); return; }
            LoginReq r = ctx.bodyAsClass(LoginReq.class);
            ctx.json(auth.login(ctx, r.user(), r.password()));
        });
        app.get("/api/me", ctx -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("user", auth == null ? "open" : auth.me().get("user"));
            Company act = svc.getCompany().active();
            out.put("activeId", act.id());
            out.put("companies", svc.listCompanies().execute().stream().map(Json::json).toList());
            ctx.json(out);
        });
        app.post("/api/logout", ctx -> {
            if (auth != null) auth.logout(ctx);
            ctx.json(Map.of("ok", true));
        });
        app.post("/api/storage/retry", ctx -> { service(ctx).retryStorageJobs().execute(); ctx.json(Map.of("ok", true)); });

        new TimesheetRoutes(this::service).register(app);
        new CompanyRoutes(this::service).register(app);
        new ConfigRoutes(this::service).register(app);
        new NoteRoutes(this::service).register(app);
        new DocumentRoutes(this::service).register(app);
        new KanbanRoutes(this::service).register(app);
        new AssistRoutes(svc).register(app);
        new DiarioRoutes(this::service).register(app);
        new VaultRoutes(this::service).register(app);
        new HttpClientRoutes(this::service).register(app);
        new SqlClientRoutes(this::service).register(app);
        new SupportTicketRoutes(this::service).register(app);
        new SearchRoutes(this::service).register(app);
        new AlertRoutes(this::service).register(app);
        new GraphRoutes(this::service).register(app);
        new MonitorRoutes(this::service).register(app);
        app.events(events -> events.serverStopped(svc::closeResources));
        return app;
    }

    /**
     * Bind policy: with credentials, expose on all interfaces (the deployment is
     * behind the edge proxy). Without them, only loopback unless PONTO_OPEN_MODE
     * was set explicitly, so an unauthenticated API is never reachable by
     * default.
     */
    private String bindHost() {
        return bindPolicy(auth != null, System.getenv("PONTO_OPEN_MODE"), System.getenv("PONTO_HOST"));
    }

    /**
     * Bind policy, kept as a pure function so it is unit-testable. With
     * credentials the app is meant to be reached through the edge proxy, so it
     * binds everywhere. Without them it binds to loopback unless the operator
     * explicitly set PONTO_OPEN_MODE=1 — an unauthenticated API is never
     * exposed by accident.
     */
    static String bindPolicy(boolean authConfigured, String openMode, String host) {
        if (authConfigured) return "0.0.0.0";
        if (openMode != null && !openMode.isBlank()
                && !openMode.equalsIgnoreCase("0") && !openMode.equalsIgnoreCase("false") && !openMode.equalsIgnoreCase("no")) {
            return host == null || host.isBlank() ? "0.0.0.0" : host.trim();
        }
        return "127.0.0.1";
    }

    public void start() {
        svc.startBackgroundWorkers();
        Javalin app = application();
        // Open mode (no credentials configured) is allowed only when the operator
        // asked for it explicitly (PONTO_OPEN_MODE=1): otherwise the bind is
        // limited to loopback so an unauthenticated API is never exposed.
        String host = bindHost();
        app.start(host, port);
        System.out.println("ponto web  http://" + host + ":" + port + "   db " + svc.getConfig().dbPath());
        if (auth == null) {
            if (host.equals("127.0.0.1") || host.equals("localhost"))
                System.out.println("  open mode: no credentials set - listening on loopback only (PONTO_OPEN_MODE=1 to expose)");
            else
                System.out.println("  open mode: NO LOGIN - PONTO_OPEN_MODE=1 with PONTO_WEB_USER/PASSWORD unset");
        }
        var stopped = new java.util.concurrent.CountDownLatch(1);
        Thread hook = new Thread(() -> { app.stop(); stopped.countDown(); }, "ponto-shutdown");
        Runtime.getRuntime().addShutdownHook(hook);
        try { stopped.await(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        finally { app.stop(); try { Runtime.getRuntime().removeShutdownHook(hook); } catch (IllegalStateException ignored) { } }
    }

    /**
     * gzip on the wire. Jetty's GzipHandler wraps the handler chain before the
     * server starts: the React build (one entry + one file per tab) and the JSON
     * answers travel about 4x smaller. Text types only, so PDF, .xls and uploads
     * go out untouched, and a handler that refuses to install only costs
     * bandwidth -- never the server.
     */
    private static void gzip(Javalin app) {
        // serverStarting, e não serverStarted: o Jetty recusa insertHandler
        // num handler já iniciado
        app.events(events -> events.serverStarting(() -> {
            try {
                var handler = new org.eclipse.jetty.server.handler.gzip.GzipHandler();
                handler.setMinGzipSize(1024);
                handler.addIncludedMethods("GET", "POST", "PUT", "PATCH", "DELETE");
                handler.addIncludedMimeTypes("text/html", "text/css", "text/plain", "text/javascript",
                        "application/javascript", "application/json", "application/manifest+json",
                        "image/svg+xml", "application/xml", "text/xml");
                app.jettyServer().server().insertHandler(handler);
            } catch (Exception e) {
                System.err.println("gzip off: " + e.getClass().getSimpleName());
            }
        }));
    }

    private CompanyScope service(Context ctx) {
        CompanyScope selected = ctx.attribute("service");
        if (selected == null) throw new Bad("empresa obrigatória");
        return selected;
    }

    private static String requestId(Context ctx) {
        String id = ctx.attribute("requestId");
        return id == null ? "unknown" : id;
    }

    private static void error(Context ctx, int status, String message) {
        ctx.status(status).json(Map.of("error", message == null ? "Requisição inválida." : message, "requestId", requestId(ctx)));
    }

    record LoginReq(String user, String password) { }
}
