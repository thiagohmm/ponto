package ponto.adapter.in.web;

import ponto.application.port.in.CompanyScope;
import ponto.domain.model.timesheet.JustCategory;
import io.javalin.Javalin;
import io.javalin.http.Context;
import java.util.Map;
import java.util.function.Function;

/** HTTP adapter for the config context: app config and just-category catalog. */
final class ConfigRoutes {
    private final Function<Context, CompanyScope> service;

    ConfigRoutes(Function<Context, CompanyScope> service) { this.service = service; }

    void register(Javalin app) {
        app.get("/api/config", this::config);
        app.put("/api/config", this::configPut);
        app.get("/api/just-categories", this::justCategories);
    }

    private void config(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        ctx.json(svc.getConfig().execute());
    }

    private void configPut(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        ConfigReq r = ctx.bodyAsClass(ConfigReq.class);
        ctx.json(svc.updateConfig().execute(r.who(), r.off(), r.daily(), r.flag(r.vacuum()), s -> { }));
    }

    private void justCategories(Context ctx) {
        ctx.json(Map.of("categories", JustCategory.catalog()));
    }

    record ConfigReq(String who, String off, String daily, Boolean vacuum) {
        boolean flag(Boolean value) { return Boolean.TRUE.equals(value); }
    }
}
