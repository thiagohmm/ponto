package ponto.adapter.in.web;

import io.javalin.Javalin;
import io.javalin.http.Context;
import ponto.application.port.in.CompanyScope;
import ponto.application.port.in.SearchProvider;
import ponto.domain.model.search.SearchHit;
import ponto.domain.model.common.Snippets;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * HTTP adapter for the global (Ctrl/Cmd+K) search overlay: one unified search
 * across notes, support tickets and kanban cards, plus the shared SQL snippets.
 */
final class SearchRoutes {
    private final Function<Context, CompanyScope> service;

    SearchRoutes(Function<Context, CompanyScope> service) {
        this.service = service;
    }

    void register(Javalin app) {
        app.get("/api/search", this::search);
        app.get("/api/snippets", this::snippets);
    }

    private void search(Context ctx) {
        String q = ctx.queryParam("q");
        List<SearchHit> hits = service.apply(ctx).search().search(q);
        Map<String, Object> out = Map.of("hits", hits.stream().map(SearchRoutes::hit).toList());
        ctx.json(out);
    }

    private void snippets(Context ctx) {
        ctx.json(Map.of("snippets", Snippets.CATALOG.stream().map(s ->
                Map.of("label", s.label(), "sql", s.sql())).toList()));
    }

    private static Map<String, Object> hit(SearchHit h) {
        return Map.of("kind", h.kind(), "id", h.id(), "title", h.title(),
                "subtitle", h.subtitle() == null ? "" : h.subtitle(), "route", h.route());
    }
}
