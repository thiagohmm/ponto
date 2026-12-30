package ponto.adapter.in.web;

import static ponto.adapter.in.web.TextUtil.nz;

import ponto.application.port.in.CompanyScope;
import ponto.domain.exception.Bad;
import ponto.domain.model.company.Company;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/** HTTP adapter for the company registry context. */
final class CompanyRoutes {
    private final Function<Context, CompanyScope> service;

    CompanyRoutes(Function<Context, CompanyScope> service) { this.service = service; }

    void register(Javalin app) {
        app.get("/api/companies", this::companies);
        app.post("/api/companies", this::companyCreate);
        app.put("/api/companies/active", this::companyActive);
        app.put("/api/companies/{id}", this::companyUpdate);
        app.delete("/api/companies/{id}", this::companyDelete);
    }

    private void companies(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        Company act = svc.getCompany().active();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("activeId", act.id());
        out.put("companies", svc.listCompanies().execute().stream().map(Json::json).toList());
        ctx.json(out);
    }

    private void companyCreate(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        CompanyReq r = ctx.bodyAsClass(CompanyReq.class);
        Company c = svc.createCompany().execute(nz(r.name()), r.off(), r.daily(), r.bankPeriod(), r.tolerance());
        ctx.status(HttpStatus.CREATED).json(Json.json(c));
    }

    private void companyUpdate(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        CompanyReq r = ctx.bodyAsClass(CompanyReq.class);
        ctx.json(Json.json(svc.updateCompany().execute(id, r.name(), r.off(), r.daily(), r.bankPeriod(), r.tolerance())));
    }

    private void companyDelete(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        svc.deleteCompany().execute(id);
        ctx.json(Map.of("ok", true, "id", id));
    }

    private void companyActive(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        CompanyReq r = ctx.bodyAsClass(CompanyReq.class);
        if (r.id() == null) throw new Bad("id obrigatório");
        Company c = svc.getCompany().byId(r.id());
        Map<String, Object> out = new LinkedHashMap<>(Json.json(c));
        out.put("activeId", c.id());
        ctx.json(out);
    }


    record CompanyReq(Integer id, String name, String off, String daily, String bankPeriod, String tolerance) { }
}
