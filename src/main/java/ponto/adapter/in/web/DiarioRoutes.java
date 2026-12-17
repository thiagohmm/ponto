package ponto.adapter.in.web;

import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import ponto.application.port.in.CompanyScope;
import ponto.domain.exception.Bad;
import ponto.domain.model.common.Time;
import ponto.domain.model.timesheet.TimesheetRules;

import java.time.LocalDate;
import java.util.function.Function;

/** Day digest page: timeline + charts + AI summary persisted in day_digest. */
final class DiarioRoutes {
    private final Function<Context, CompanyScope> scope;

    DiarioRoutes(Function<Context, CompanyScope> scope) {
        this.scope = scope;
    }

    void register(Javalin app) {
        app.get("/api/diario", this::get);
        app.post("/api/diario/resumo", this::resumo);
    }

    private void get(Context ctx) {
        CompanyScope svc = scope.apply(ctx);
        LocalDate dia = TimesheetRules.parseDate(ctx.queryParam("dia"), Time.today());
        ctx.json(svc.getDailySnapshot().execute(dia));
    }

    private void resumo(Context ctx) {
        CompanyScope svc = scope.apply(ctx);
        ResumoReq r = ctx.bodyAsClass(ResumoReq.class);
        LocalDate dia = TimesheetRules.parseDate(r == null ? null : r.dia(), Time.today());
        if (dia == null) throw new Bad("data obrigatória");
        ctx.status(HttpStatus.OK).json(svc.generateDailyDigest().execute(dia));
    }

    record ResumoReq(String dia) { }
}
