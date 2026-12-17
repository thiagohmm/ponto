package ponto.adapter.in.web;

import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import ponto.application.port.in.CompanyScope;
import ponto.domain.exception.Bad;
import ponto.domain.model.tickets.SupportTicket;
import ponto.domain.model.tickets.SupportTicketStatus;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** HTTP adapter for per-company support ticket links. */
final class SupportTicketRoutes {
    private final Function<Context, CompanyScope> service;

    SupportTicketRoutes(Function<Context, CompanyScope> service) {
        this.service = service;
    }

    void register(Javalin app) {
        app.get("/api/tickets", this::list);
        app.post("/api/tickets", this::create);
        app.put("/api/tickets/{id}", this::update);
        app.patch("/api/tickets/{id}/status", this::changeStatus);
        app.delete("/api/tickets/{id}", this::delete);
    }

    private void list(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        String q = ctx.queryParam("q");
        SupportTicketStatus status = SupportTicketStatus.fromFilter(ctx.queryParam("status"));
        String system = ctx.queryParam("system");

        List<SupportTicket> filtered = svc.listTickets().list(q, status, system);
        List<SupportTicket> all = (q == null || q.isBlank()) && status == null && (system == null || system.isBlank())
                ? filtered
                : svc.listTickets().list(null, null, null);

        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("total", all.size());
        for (SupportTicketStatus st : SupportTicketStatus.values()) {
            counts.put(st.code(), 0);
        }
        for (SupportTicket t : all) {
            counts.merge(t.status().code(), 1, Integer::sum);
        }
        // Arquivados ficam fora de `all`, então o chip "Arquivado" precisa da própria contagem.
        counts.put(SupportTicketStatus.ARQUIVADO.code(),
                svc.listTickets().list(null, SupportTicketStatus.ARQUIVADO, null).size());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tickets", filtered.stream().map(Json::json).toList());
        out.put("systems", svc.listTickets().systems());
        out.put("counts", counts);
        ctx.json(out);
    }

    private void create(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        TicketReq r = ctx.bodyAsClass(TicketReq.class);
        SupportTicket created = svc.createTicket().execute(
                r.code(), r.title(), r.url(), r.status(),
                r.system(), r.openedAt(), r.notes(),
                r.noteId(), r.kanbanCardId());
        ctx.status(HttpStatus.CREATED).json(Json.json(created));
    }

    private void update(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        TicketReq r = ctx.bodyAsClass(TicketReq.class);
        if (r.revision() == null || r.revision() < 1) throw new Bad("revision obrigatória");
        SupportTicket updated = svc.updateTicket().execute(
                id, r.code(), r.title(), r.url(), r.status(),
                r.system(), r.openedAt(), r.notes(),
                r.noteId(), r.kanbanCardId(), r.revision());
        ctx.json(Json.json(updated));
    }

    private void changeStatus(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        StatusReq r = ctx.bodyAsClass(StatusReq.class);
        if (r.revision() == null || r.revision() < 1) throw new Bad("revision obrigatória");
        SupportTicket updated = svc.updateTicket().changeStatus(id, r.status(), r.revision());
        ctx.json(Json.json(updated));
    }

    private void delete(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        svc.deleteTicket().execute(id);
        ctx.json(Map.of("ok", true, "id", id));
    }

    record TicketReq(
            String code,
            String title,
            String url,
            String status,
            String system,
            String openedAt,
            String notes,
            Integer noteId,
            Integer kanbanCardId,
            Integer revision
    ) {}

    record StatusReq(String status, Integer revision) {}
}
