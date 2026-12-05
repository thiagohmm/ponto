package ponto.adapter.in.web;

import ponto.domain.exception.Bad;
import ponto.domain.exception.NeedConfirm;
import ponto.domain.exception.Problema;
import ponto.Ver;
import ponto.domain.model.Company;
import ponto.domain.model.Entry;
import ponto.domain.model.Report;
import ponto.application.port.in.CompanyScope;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.domain.model.BankDay;
import ponto.domain.model.BankSnapshot;
import ponto.domain.model.BankSummary;
import ponto.domain.model.EntriesPage;
import ponto.domain.model.EntryTotals;
import ponto.domain.model.MonthSaldo;
import ponto.domain.model.TimesheetRules;
import ponto.domain.model.Str;
import ponto.adapter.in.web.Json;
import ponto.adapter.in.web.Json3;
import ponto.domain.model.Period;

import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import io.javalin.http.staticfiles.Location;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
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

        app.get("/api/home", ctx -> ctx.json(service(ctx).getHome().execute()));
        app.get("/api/entries", this::list);
        app.get("/api/entries/{id}", this::one);
        app.post("/api/entries", this::create);
        app.put("/api/entries/{id}", this::update);
        app.delete("/api/entries/{id}", this::delete);
        app.delete("/api/days/{dia}", this::deleteDay);
        app.put("/api/days/{dia}/falta", this::falta);
        app.put("/api/days/{dia}/normal", this::normal);
        app.get("/api/day", this::day);
        app.get("/api/holiday", this::holiday);
        app.get("/api/bank", this::bank);
        app.get("/api/sum", this::sum);
        app.get("/api/export/{kind}", this::export);
        app.get("/api/config", ctx -> ctx.json(service(ctx).getConfig().execute()));
        app.put("/api/config", this::config);
        app.get("/api/just-categories", ctx -> ctx.json(Map.of("categories", ponto.domain.model.JustCategory.catalog())));
        app.get("/api/companies", this::companies);
        app.post("/api/companies", this::companyCreate);
        app.put("/api/companies/active", this::companyActive);
        app.put("/api/companies/{id}", this::companyUpdate);
        app.delete("/api/companies/{id}", this::companyDelete);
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

    private static Map<String, Object> entryJson(CompanyScope svc, Entry entry) {
        return entryJson(svc, entry, svc.getDayDetails().calendar().extraDays());
    }

    private static Map<String, Object> entryJson(CompanyScope svc, Entry entry, java.util.Set<LocalDate> extraOff) {
        return Json.json(entry, svc.getDayDetails().calendar().off(entry.dia(), extraOff));
    }

    private void list(Context ctx) {
        CompanyScope svc = service(ctx);
        String q = ctx.queryParam("q");
        String dia = ctx.queryParam("dia");
        String fromRaw = ctx.queryParam("from");
        String toRaw = ctx.queryParam("to");
        int n = Math.min(1000, Math.max(1, intParam(ctx, "n", 40)));
        int skip = intParam(ctx, "skip", 0);
        boolean range = !isBlank(fromRaw) && !isBlank(toRaw);
        EntriesPage page;
        if (range) {
            LocalDate from = TimesheetRules.parseDate(fromRaw, null);
            LocalDate to = TimesheetRules.parseDate(toRaw, null);
            if (from == null || to == null) throw new Bad("from/to: use uma data como 2026-09-01");
            if (to.isBefore(from)) { LocalDate x = from; from = to; to = x; }
            page = svc.listEntries().entriesRange(from, to, q, n, skip);
        } else {
            page = svc.listEntries().entriesList(q, dia, n, skip);
        }
        var extraOff = svc.getDayDetails().calendar().extraDays();
        List<Entry> rows = page.entries();
        EntryTotals tot = page.totals();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", page.total());
        out.put("shown", rows.size());
        out.put("skip", skip);
        out.put("mins", tot.mins());
        out.put("dur", tot.dur());
        out.put("hours", tot.hours());
        out.put("open", tot.open());
        out.put("overtime", page.overtime());
        out.put("faltas", page.faltas().stream().map(Str::iso).toList());
        out.put("normais", page.normais().stream().map(Str::iso).toList());
        out.put("entries", rows.stream().map(e -> entryJson(svc, e, extraOff)).toList());
        ctx.json(out);
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }

    private void one(Context ctx) {
        CompanyScope svc = service(ctx);
        ctx.json(entryJson(svc, svc.listEntries().byId(ctx.pathParamAsClass("id", Integer.class).get())));
    }

    private void create(Context ctx) {
        CompanyScope svc = service(ctx);
        EntryReq r = ctx.bodyAsClass(EntryReq.class);
        LocalDate dia = TimesheetRules.parseDate(r.dia(), ponto.domain.model.Time.today());
        LocalTime tin = TimesheetRules.parseTime(r.tin());
        LocalTime tout = TimesheetRules.parseTime(r.tout());
        Entry e = svc.registerEntry().execute(new RegisterEntryUseCase.Command(dia, tin, tout, nz(r.just()), r.flag(r.closeOpen()),
                r.flag(r.confirmMidnight()), r.flag(r.confirmOverlap())));
        ctx.status(HttpStatus.CREATED).json(entryJson(svc, e));
    }

    private void update(Context ctx) {
        CompanyScope svc = service(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        EntryReq r = ctx.bodyAsClass(EntryReq.class);
        Entry cur = svc.listEntries().byId(id);
        LocalDate dia = TimesheetRules.parseDate(r.dia(), cur.dia());
        LocalTime tin = r.tin() == null ? cur.tin() : TimesheetRules.parseTime(r.tin());
        LocalTime tout = r.tout() == null ? cur.tout() : TimesheetRules.parseTime(r.tout());
        String just = r.just() == null ? cur.just() : r.just();
        Entry e = svc.updateEntry().execute(new UpdateEntryUseCase.Command(id, dia, tin, tout, just, r.flag(r.confirmMidnight()), r.flag(r.confirmOverlap())));
        ctx.json(entryJson(svc, e));
    }

    private void delete(Context ctx) {
        CompanyScope svc = service(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        svc.deleteEntry().execute(id);
        ctx.json(Map.of("ok", true, "id", id));
    }

    private void deleteDay(Context ctx) {
        CompanyScope svc = service(ctx);
        LocalDate d = TimesheetRules.parseDate(ctx.pathParam("dia"), null);
        if (d == null) throw new Bad("data obrigatória");
        int n = svc.deleteDay().execute(d);
        ctx.json(Map.of("ok", true, "deleted", n, "dia", Str.d(d)));
    }

    private void day(Context ctx) {
        CompanyScope svc = service(ctx);
        LocalDate d = TimesheetRules.parseDate(ctx.queryParam("dia"), ponto.domain.model.Time.today());
        List<Entry> rows = svc.listEntries().on(d);
        String lastOut = "";
        LocalTime best = null;
        for (Entry e : rows) if (e.tout() != null && (best == null || e.tout().isAfter(best))) best = e.tout();
        if (best != null) lastOut = Str.t(best);
        List<Entry> open = rows.stream().filter(e -> e.tin() != null && e.tout() == null).toList();
        String off = svc.getDayDetails().holiday(d);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dia", Str.d(d));
        out.put("diaIso", Str.iso(d));
        out.put("d3", Str.d3(d));
        out.put("holiday", off);
        out.put("falta", svc.getDayDetails().falta(d));
        out.put("normal", svc.getDayDetails().normal(d));
        out.put("lastOut", lastOut);
        out.put("open", open.stream().map(e -> Json.json(e, off)).toList());
        out.put("entries", rows.stream().map(e -> Json.json(e, off)).toList());
        ctx.json(out);
    }

    private void holiday(Context ctx) {
        CompanyScope svc = service(ctx);
        LocalDate d = TimesheetRules.parseDate(ctx.queryParam("dia"), ponto.domain.model.Time.today());
        ctx.json(Map.of("dia", Str.d(d), "off", svc.getDayDetails().holiday(d)));
    }

    private void sum(Context ctx) {
        CompanyScope svc = service(ctx);
        LocalDate from = range(ctx, "from", true);
        LocalDate to = range(ctx, "to", false);
        if (to.isBefore(from)) { LocalDate x = from; from = to; to = x; }
        Report r = svc.generateReport().execute(from, to);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", Str.d(from));
        out.put("to", Str.d(to));
        out.put("who", r.h().who());
        out.put("company", r.h().company());
        out.put("total", r.totalLabel());
        out.put("hours", r.totalDec());
        out.put("lines", r.lines().size());
        out.put("open", r.openLines());
        out.put("saldo", r.saldoLabel());
        out.put("saldoMins", r.saldoMins());
        out.put("faltas", r.faltas());
        out.put("plano", r.planoLabel());
        out.put("days", r.summary().stream().map(Json::jsonDay).toList());
        ctx.json(out);
    }

    /** Month bank: saldo + plan, the days of the month chart, the 12-month history. */
    private void bank(Context ctx) {
        CompanyScope svc = service(ctx);
        String raw = ctx.queryParam("ym");
        YearMonth ym;
        if (raw == null || raw.isBlank()) ym = ponto.domain.model.Time.month();
        else {
            try { ym = YearMonth.parse(raw); }
            catch (RuntimeException e) { throw new Bad("mês: '" + raw + "'  (AAAA-MM)"); }
        }
        var snap = svc.getBankSnapshot().snapshot(ym, 12);
        Map<String, Object> out = new LinkedHashMap<>(Json.jsonBank(snap.bank()));
        out.put("days", snap.days().stream().map(Json::jsonBankDay).toList());
        out.put("months", snap.months().stream().map(Json::jsonMonthSaldo).toList());
        ctx.json(out);
    }

    /** Mark or clear the whole-day falta flag (`{ "on": true|false }`). */
    private void falta(Context ctx) {
        CompanyScope svc = service(ctx);
        LocalDate d = TimesheetRules.parseDate(ctx.pathParam("dia"), null);
        if (d == null) throw new Bad("data obrigatória");
        FaltaReq r = ctx.bodyAsClass(FaltaReq.class);
        boolean on = Boolean.TRUE.equals(r.on());
        String warn = on ? svc.getDayDetails().faltaWarn(d) : "";
        svc.setDayFlag().setFalta(d, on);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("dia", Str.d(d));
        out.put("diaIso", Str.iso(d));
        out.put("falta", on);
        out.put("warn", warn);
        ctx.json(out);
    }

    /** Mark or clear the whole-day "dia normal" flag (`{ "on": true|false }`). */
    private void normal(Context ctx) {
        CompanyScope svc = service(ctx);
        LocalDate d = TimesheetRules.parseDate(ctx.pathParam("dia"), null);
        if (d == null) throw new Bad("data obrigatória");
        FlagReq r = ctx.bodyAsClass(FlagReq.class);
        boolean on = Boolean.TRUE.equals(r.on());
        String warn = on ? svc.getDayDetails().normalWarn(d) : "";
        svc.setDayFlag().setNormal(d, on);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("dia", Str.d(d));
        out.put("diaIso", Str.iso(d));
        out.put("normal", on);
        out.put("warn", warn);
        ctx.json(out);
    }

    private void export(Context ctx) {
        CompanyScope svc = service(ctx);
        String kind = ctx.pathParam("kind").toLowerCase();
        if (!List.of("pdf", "xls", "csv").contains(kind)) throw new Bad("exportar: pdf, xls ou csv");
        LocalDate from = range(ctx, "from", true);
        LocalDate to = range(ctx, "to", false);
        if (to.isBefore(from)) { LocalDate x = from; from = to; to = x; }
        byte[] bytes = write(svc, kind, from, to);
        String name = Ver.NAME + "-" + Str.iso(from) + "_" + Str.iso(to) + "." + kind;
        String mime = switch (kind) {
            case "pdf" -> "application/pdf";
            case "xls" -> "application/vnd.ms-excel";
            default -> "text/csv; charset=utf-8";
        };
        ctx.contentType(mime);
        ctx.header("Content-Disposition", "attachment; filename=\"" + name + "\"");
        ctx.result(bytes);
    }

    private void config(Context ctx) {
        CompanyScope svc = service(ctx);
        ConfigReq r = ctx.bodyAsClass(ConfigReq.class);
        ctx.json(svc.updateConfig().execute(r.who(), r.off(), r.daily(), r.flag(r.vacuum()), s -> { }));
    }

    private void companies(Context ctx) {
        CompanyScope svc = service(ctx);
        Company act = svc.getCompany().active();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("activeId", act.id());
        out.put("companies", svc.listCompanies().execute().stream().map(Json::json).toList());
        ctx.json(out);
    }

    private void companyCreate(Context ctx) {
        CompanyScope svc = service(ctx);
        CompanyReq r = ctx.bodyAsClass(CompanyReq.class);
        Company c = svc.createCompany().execute(nz(r.name()), r.off(), r.daily());
        ctx.status(HttpStatus.CREATED).json(Json.json(c));
    }

    private void companyUpdate(Context ctx) {
        CompanyScope svc = service(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        CompanyReq r = ctx.bodyAsClass(CompanyReq.class);
        ctx.json(Json.json(svc.updateCompany().execute(id, r.name(), r.off(), r.daily())));
    }

    private void companyDelete(Context ctx) {
        CompanyScope svc = service(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        svc.deleteCompany().execute(id);
        ctx.json(Map.of("ok", true, "id", id));
    }

    private void companyActive(Context ctx) {
        CompanyScope svc = service(ctx);
        CompanyReq r = ctx.bodyAsClass(CompanyReq.class);
        if (r.id() == null) throw new Bad("id obrigatório");
        Company c = svc.getCompany().byId(r.id());
        Map<String, Object> out = new LinkedHashMap<>(Json.json(c));
        out.put("activeId", c.id());
        ctx.json(out);
    }

    /**
     * Temp file, render, read, delete: the writers take a Path, the HTTP
     * response is built from bytes. (The terminal flow calls the writers
     * directly on its target file.)
     */
    private byte[] write(CompanyScope svc, String kind, LocalDate from, LocalDate to) {
        Report r = svc.generateReport().execute(from, to);
        if (r.lines().isEmpty()) throw new Problema("nada entre " + new Period(from, to).label());
        try {
            Path tmp = java.nio.file.Files.createTempFile("ponto-", "." + kind);
            try {
                return switch (kind) {
                    case "csv" -> svc.reportExporter().toCsv(r);
                    case "xls" -> svc.reportExporter().toXls(r);
                    case "pdf" -> svc.reportExporter().toPdf(r);
                    default -> throw new Bad("exportar: " + kind);
                };
            } finally {
                java.nio.file.Files.deleteIfExists(tmp);
            }
        } catch (java.io.IOException e) {
            throw new Problema("exportar: " + e.getMessage());
        }
    }

    private static int intParam(Context ctx, String name, int def) {
        String v = ctx.queryParam(name);
        if (v == null || v.isBlank()) return def;
        try { return Math.max(0, Integer.parseInt(v)); }
        catch (NumberFormatException e) { throw new Bad("valor inválido para " + name + ": '" + v + "'"); }
    }

    private LocalDate range(Context ctx, String name, boolean start) {
        CompanyScope svc = service(ctx);
        String q = ctx.queryParam(name);
        if (q != null && !q.isBlank()) return TimesheetRules.parseDate(q, null);
        var home = svc.getHome().execute();
        String fallback = start ? home.min() : home.max();
        if (fallback == null || fallback.isBlank())
            return start ? ponto.domain.model.Time.today().withDayOfMonth(1) : ponto.domain.model.Time.today();
        return TimesheetRules.parseDate(fallback, start ? ponto.domain.model.Time.today().withDayOfMonth(1) : ponto.domain.model.Time.today());
    }

    private static String nz(String s) { return s == null ? "" : s; }

    record EntryReq(String dia, String tin, String tout, String just,
                    Boolean closeOpen, Boolean confirmMidnight, Boolean confirmOverlap) {
        boolean flag(Boolean value) { return Boolean.TRUE.equals(value); }
    }
    record ConfigReq(String who, String off, String daily, Boolean vacuum) {
        boolean flag(Boolean value) { return Boolean.TRUE.equals(value); }
    }

    record FaltaReq(Boolean on) { }

    record FlagReq(Boolean on) { }

    record CompanyReq(Integer id, String name, String off, String daily) { }

    record LoginReq(String user, String password) { }
}
