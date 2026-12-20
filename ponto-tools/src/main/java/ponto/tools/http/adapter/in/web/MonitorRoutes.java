package ponto.tools.http.adapter.in.web;

import io.javalin.Javalin;
import io.javalin.http.Context;
import ponto.tools.http.application.port.in.HttpToolScope;
import ponto.tools.http.application.port.in.ManageMonitorsUseCase;
import ponto.tools.http.application.port.in.ManageMonitorsUseCase.MonitorCommand;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** REST API for availability monitors — depends exclusively on HttpToolScope ports. */
public final class MonitorRoutes {
    private final HttpToolScope scope;

    public MonitorRoutes(HttpToolScope scope) {
        this.scope = scope;
    }

    public void register(Javalin app) {
        app.get("/api/monitors", this::listMonitors);
        app.post("/api/monitors", this::createMonitor);
        app.get("/api/monitors/settings", this::getSettings);
        app.put("/api/monitors/settings", this::updateSettings);
        app.get("/api/monitors/{id}", this::getMonitor);
        app.put("/api/monitors/{id}", this::updateMonitor);
        app.delete("/api/monitors/{id}", this::deleteMonitor);
        app.post("/api/monitors/{id}/pause", this::pauseMonitor);
        app.post("/api/monitors/{id}/resume", this::resumeMonitor);
        app.post("/api/monitors/{id}/run", this::runMonitor);
        app.get("/api/monitors/{id}/history", this::historyMonitor);
    }

    private void listMonitors(Context ctx) {
        ctx.json(Map.of("monitors", scope.manageMonitors().list()));
    }

    @SuppressWarnings("unchecked")
    private void createMonitor(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        try {
            Map<String, Object> out = scope.manageMonitors().create(commandFrom(body));
            ctx.status(201).json(out);
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage() == null ? "Requisição inválida." : e.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    private void updateMonitor(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        try {
            Map<String, Object> out = scope.manageMonitors().update(ctx.pathParam("id"), commandFrom(body));
            if (out == null) { ctx.status(404).json(Map.of("error", "Monitor não encontrado.")); return; }
            ctx.json(out);
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage() == null ? "Requisição inválida." : e.getMessage()));
        }
    }

    private void deleteMonitor(Context ctx) {
        boolean ok = scope.manageMonitors().delete(ctx.pathParam("id"));
        if (!ok) { ctx.status(404).json(Map.of("error", "Monitor não encontrado.")); return; }
        ctx.json(Map.of("ok", true));
    }

    private void pauseMonitor(Context ctx) {
        Map<String, Object> out = scope.manageMonitors().setPaused(ctx.pathParam("id"), true);
        if (out == null) { ctx.status(404).json(Map.of("error", "Monitor não encontrado.")); return; }
        ctx.json(out);
    }

    private void resumeMonitor(Context ctx) {
        Map<String, Object> out = scope.manageMonitors().setPaused(ctx.pathParam("id"), false);
        if (out == null) { ctx.status(404).json(Map.of("error", "Monitor não encontrado.")); return; }
        ctx.json(out);
    }

    private void runMonitor(Context ctx) {
        Map<String, Object> out;
        try {
            out = scope.runMonitor().runNow(ctx.pathParam("id"));
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage() == null ? "Requisição inválida." : e.getMessage()));
            return;
        }
        if (out == null) { ctx.status(404).json(Map.of("error", "Monitor não encontrado.")); return; }
        ctx.json(out);
    }

    private void getMonitor(Context ctx) {
        Map<String, Object> out = scope.manageMonitors().get(ctx.pathParam("id"));
        if (out == null) { ctx.status(404).json(Map.of("error", "Monitor não encontrado.")); return; }
        ctx.json(out);
    }

    private void historyMonitor(Context ctx) {
        int limit = 100;
        String raw = ctx.queryParam("limit");
        if (raw != null) {
            try { limit = Integer.parseInt(raw.trim()); } catch (NumberFormatException ignored) { limit = 100; }
        }
        Map<String, Object> out = scope.manageMonitors().history(ctx.pathParam("id"), limit);
        if (out == null) { ctx.status(404).json(Map.of("error", "Monitor não encontrado.")); return; }
        ctx.json(out);
    }

    private void getSettings(Context ctx) {
        ctx.json(scope.manageMonitors().settings());
    }

    @SuppressWarnings("unchecked")
    private void updateSettings(Context ctx) {
        Map<?, ?> body = ctx.bodyAsClass(Map.class);
        if (body == null) { ctx.status(400).json(Map.of("error", "Corpo inválido.")); return; }
        try {
            ctx.json(scope.manageMonitors().updateSettings((Map<String, Object>) body));
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage() == null ? "Requisição inválida." : e.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    private static MonitorCommand commandFrom(Map<?, ?> body) {
        if (body == null) throw new IllegalArgumentException("Corpo inválido.");
        String name = str(body.get("name"));
        String itemId = str(body.get("itemId"));
        String environmentId = str(body.get("environmentId"));
        int interval = intOf(body.get("intervalSeconds"), 30);
        int timeout = intOf(body.get("timeoutSeconds"), 30);
        int expectedStatus = intOf(body.get("expectedStatus"), 200);
        long maxResponseMs = longOf(body.get("maxResponseMs"), 0L);
        int failureThreshold = intOf(body.get("failureThreshold"), 2);
        String jsonPath = str(body.get("jsonPath"));
        String jsonEquals = str(body.get("jsonEquals"));
        boolean validation = Boolean.TRUE.equals(body.get("validationEnabled"));
        return new MonitorCommand(name, itemId, environmentId, interval, timeout, expectedStatus,
                maxResponseMs, failureThreshold, jsonPath, jsonEquals, validation);
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o).trim();
    }

    private static int intOf(Object o, int def) {
        if (o == null) return def;
        if (o instanceof Number n) return n.intValue();
        try { return Integer.parseInt(String.valueOf(o).trim()); } catch (Exception e) { return def; }
    }

    private static long longOf(Object o, long def) {
        if (o == null) return def;
        if (o instanceof Number n) return n.longValue();
        try { return Long.parseLong(String.valueOf(o).trim()); } catch (Exception e) { return def; }
    }
}
