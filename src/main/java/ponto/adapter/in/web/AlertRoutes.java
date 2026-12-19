package ponto.adapter.in.web;

import io.javalin.Javalin;
import io.javalin.http.Context;
import ponto.application.port.in.CompanyScope;
import ponto.domain.exception.Bad;
import ponto.domain.model.alerts.Alert;
import ponto.domain.model.alerts.AlertSettings;
import ponto.domain.model.alerts.AlertsView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** HTTP adapter for the alerts center: the list and the per-company thresholds. */
final class AlertRoutes {
    private final Function<Context, CompanyScope> service;

    AlertRoutes(Function<Context, CompanyScope> service) { this.service = service; }

    void register(Javalin app) {
        app.get("/api/alerts", this::list);
        app.put("/api/alerts/settings", this::saveSettings);
    }

    private void list(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        ctx.json(view(svc.listAlerts().execute()));
    }

    private void saveSettings(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        SettingsReq r = ctx.bodyAsClass(SettingsReq.class);
        if (r == null || r.ticketDays() == null) throw new Bad("ticketDays obrigatório");
        if (r.cardStuckDays() == null) throw new Bad("cardStuckDays obrigatório");
        if (r.blockDays() == null) throw new Bad("blockDays obrigatório");
        AlertSettings s = svc.updateAlertSettings().execute(r.ticketDays(), r.cardStuckDays(), r.blockDays());
        ctx.json(settings(s));
    }

    /** The JSON contract of GET /api/alerts (mirrored by web/src/types.ts). */
    static Map<String, Object> view(AlertsView v) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> alerts = new ArrayList<>();
        for (Alert a : v.alerts()) alerts.add(alert(a));
        out.put("alerts", alerts);
        out.put("settings", settings(v.settings()));
        return out;
    }

    static Map<String, Object> alert(Alert a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", a.key());
        m.put("kind", a.kind().code());
        m.put("severity", a.kind().severity());
        m.put("title", a.title());
        m.put("detail", a.detail());
        m.put("route", a.route());
        m.put("when", a.when());
        return m;
    }

    static Map<String, Object> settings(AlertSettings s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ticketDays", s.ticketDays());
        m.put("cardStuckDays", s.cardStuckDays());
        m.put("blockDays", s.blockDays());
        return m;
    }

    record SettingsReq(Integer ticketDays, Integer cardStuckDays, Integer blockDays) { }
}