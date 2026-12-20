package ponto.tools.http.adapter.in.web;

import io.javalin.Javalin;
import io.javalin.http.Context;
import ponto.tools.http.application.port.in.HttpToolScope;
import ponto.tools.http.application.port.in.ManageMonitorsUseCase;
import ponto.tools.http.domain.monitor.MonitorDomain;

import java.time.Instant;
import java.util.*;

/** REST API for monitors — depends exclusively on HttpToolScope inbound ports. */
public final class MonitorRoutes {
    private final HttpToolScope scope;

    public MonitorRoutes(HttpToolScope scope) { this.scope = scope; }

    public void register(Javalin app) {
        app.get("/api/monitors", this::list);
        app.get("/api/monitors/settings", this::getSettings);
        app.put("/api/monitors/settings", this::putSettings);
        app.post("/api/monitors", this::create);
        app.put("/api/monitors/{id}", this::update);
        app.delete("/api/monitors/{id}", this::delete);
        app.post("/api/monitors/{id}/pause", this::pause);
        app.post("/api/monitors/{id}/resume", this::resume);
        app.post("/api/monitors/{id}/run", this::run);
        app.get("/api/monitors/{id}/history", this::history);
    }

    private ManageMonitorsUseCase monitors() { return scope.manageMonitors(); }

    private void list(Context ctx) {
        try {
            List<Map<String, Object>> out = new ArrayList<>();
            for (MonitorDomain.MonitorConfig cfg : monitors().list()) {
                Map<String, Object> m = monitorAsMap(cfg);
                MonitorDomain.MonitorState st = monitors().state(cfg.id());
                m.put("state", stateAsMap(st));
                m.put("stats", statsAsMap(monitors().stats(cfg.id())));
                m.put("running", monitors().isRunning(cfg.id()));
                out.add(m);
            }
            ctx.json(Map.of("monitors", out));
        } catch (Exception e) { error(ctx, e); }
    }

    private void create(Context ctx) {
        try {
            Map<?, ?> body = ctx.bodyAsClass(Map.class);
            String id = str(body.get("id"));
            if (id == null || id.isBlank()) id = UUID.randomUUID().toString();
            MonitorDomain.MonitorConfig saved = monitors().create(parse(body, id));
            ctx.status(201).json(monitorAsMap(saved));
        } catch (IllegalArgumentException e) { bad(ctx, e); }
          catch (Exception e) { error(ctx, e); }
    }

    private void update(Context ctx) {
        try {
            Map<?, ?> body = ctx.bodyAsClass(Map.class);
            MonitorDomain.MonitorConfig saved = monitors().update(ctx.pathParam("id"), parse(body, ctx.pathParam("id")));
            ctx.json(monitorAsMap(saved));
        } catch (IllegalArgumentException e) { bad(ctx, e); }
          catch (Exception e) { error(ctx, e); }
    }

    private void delete(Context ctx) {
        try { monitors().delete(ctx.pathParam("id")); ctx.json(Map.of("ok", true)); }
        catch (IllegalArgumentException e) { bad(ctx, e); }
        catch (Exception e) { error(ctx, e); }
    }

    private void pause(Context ctx) {
        try { ctx.json(monitorAsMap(monitors().pause(ctx.pathParam("id")))); }
        catch (IllegalArgumentException e) { bad(ctx, e); } catch (Exception e) { error(ctx, e); }
    }

    private void resume(Context ctx) {
        try { ctx.json(monitorAsMap(monitors().resume(ctx.pathParam("id")))); }
        catch (IllegalArgumentException e) { bad(ctx, e); } catch (Exception e) { error(ctx, e); }
    }

    private void run(Context ctx) {
        try {
            boolean accepted = monitors().runNow(ctx.pathParam("id"));
            if (!accepted) { ctx.status(409).json(Map.of("error", "Monitor indisponível para execução manual (já em execução, pausado ou inexistente).")); return; }
            ctx.json(Map.of("ok", true, "started", true));
        } catch (Exception e) { error(ctx, e); }
    }

    private void history(Context ctx) {
        try {
            int limit = ctx.queryParam("limit") == null ? 100 : Integer.parseInt(ctx.queryParam("limit"));
            List<Map<String, Object>> out = new ArrayList<>();
            for (MonitorDomain.MonitorRun r : monitors().history(ctx.pathParam("id"), limit)) out.add(runAsMap(r));
            ctx.json(Map.of("runs", out));
        } catch (Exception e) { error(ctx, e); }
    }

    private void getSettings(Context ctx) {
        try {
            MonitorDomain.MonitorSettings s = monitors().settings();
            ctx.json(Map.of("retentionDays", s.retentionDays(), "maxConcurrency", s.maxConcurrency(), "tickSeconds", s.tickSeconds()));
        } catch (Exception e) { error(ctx, e); }
    }

    private void putSettings(Context ctx) {
        try {
            Map<?, ?> body = ctx.bodyAsClass(Map.class);
            MonitorDomain.MonitorSettings saved = monitors().saveSettings(new MonitorDomain.MonitorSettings(
                    num(body.get("retentionDays"), 7), num(body.get("maxConcurrency"), 4), num(body.get("tickSeconds"), 1)));
            ctx.json(Map.of("retentionDays", saved.retentionDays(), "maxConcurrency", saved.maxConcurrency(), "tickSeconds", saved.tickSeconds()));
        } catch (IllegalArgumentException e) { bad(ctx, e); }
          catch (Exception e) { error(ctx, e); }
    }

    // —— parsing / mapping ——

    private static MonitorDomain.MonitorConfig parse(Map<?, ?> body, String id) {
        Set<Integer> statuses = new TreeSet<>();
        if (body.get("expectedStatuses") instanceof List<?> l)
            for (Object e : l) if (e instanceof Number n) statuses.add(n.intValue());
        if (statuses.isEmpty() && body.get("expectedStatus") instanceof Number n) statuses.add(n.intValue());
        if (statuses.isEmpty()) statuses.add(200);
        String jsonPath = str(body.get("jsonPath"));
        if (jsonPath != null && jsonPath.isBlank()) jsonPath = null;
        return new MonitorDomain.MonitorConfig(id, str(body.get("name")), str(body.get("requestId")),
                num(body.get("intervalSeconds"), 60), num(body.get("timeoutSeconds"), 30), statuses,
                numLong(body.get("maxResponseMs"), 5000), num(body.get("failureThreshold"), 3),
                jsonPath, jsonPath == null ? null : str(body.get("expectedValue")), str(body.get("environmentId")),
                body.get("enabled") == null || Boolean.TRUE.equals(body.get("enabled")));
    }

    static Map<String, Object> monitorAsMap(MonitorDomain.MonitorConfig c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id()); m.put("name", c.name()); m.put("requestId", c.requestId());
        m.put("intervalSeconds", c.intervalSeconds()); m.put("timeoutSeconds", c.timeoutSeconds());
        m.put("expectedStatuses", new ArrayList<>(c.expectedStatuses()));
        m.put("maxResponseMs", c.maxResponseMs()); m.put("failureThreshold", c.failureThreshold());
        m.put("jsonPath", c.jsonPath()); m.put("expectedValue", c.expectedValue());
        m.put("environmentId", c.environmentId()); m.put("enabled", c.enabled());
        return m;
    }

    static Map<String, Object> stateAsMap(MonitorDomain.MonitorState s) {
        if (s == null) return Map.of();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("health", s.health().name()); m.put("consecutiveFailures", s.consecutiveFailures());
        m.put("lastRunAt", iso(s.lastRunAt())); m.put("nextRunAt", iso(s.nextRunAt())); m.put("lastSuccessAt", iso(s.lastSuccessAt()));
        return m;
    }

    static Map<String, Object> statsAsMap(MonitorDomain.MonitorStats s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("availability24h", s.availability24h()); m.put("averageMs", s.averageMs()); m.put("p95Ms", s.p95Ms());
        m.put("runCount", s.runCount()); m.put("successCount", s.successCount());
        m.put("failureCount", s.failureCount()); m.put("degradedCount", s.degradedCount());
        List<Map<String, Object>> incidents = new ArrayList<>();
        for (MonitorDomain.MonitorStats.Incident i : s.incidents()) {
            Map<String, Object> im = new LinkedHashMap<>();
            im.put("startedAt", iso(i.startedAt())); im.put("endedAt", iso(i.endedAt()));
            im.put("failures", i.failures()); im.put("lastError", i.lastError());
            incidents.add(im);
        }
        m.put("incidents", incidents);
        return m;
    }

    static Map<String, Object> runAsMap(MonitorDomain.MonitorRun r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.id()); m.put("executedAt", iso(r.executedAt())); m.put("status", r.status());
        m.put("elapsedMs", r.elapsedMs()); m.put("outcome", r.outcome().name());
        m.put("validationDetail", r.validationDetail()); m.put("error", r.error());
        return m;
    }

    private static String iso(Instant i) { return i == null ? null : i.toString(); }
    private static String str(Object o) { return o == null ? null : String.valueOf(o); }
    private static int num(Object o, int d) { return o instanceof Number n ? n.intValue() : d; }
    private static long numLong(Object o, long d) { return o instanceof Number n ? n.longValue() : d; }
    private static void bad(Context ctx, IllegalArgumentException e) {
        ctx.status(400).json(Map.of("error", e.getMessage() == null ? "Requisição inválida." : e.getMessage()));
    }
    private static void error(Context ctx, Exception e) {
        ctx.status(500).json(Map.of("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
    }
}
