package ponto.adapter.in.web;

import io.javalin.Javalin;
import io.javalin.http.Context;
import ponto.application.port.in.CompanyScope;
import ponto.domain.exception.Bad;
import ponto.domain.model.graph.GraphEdge;
import ponto.domain.model.graph.GraphNode;
import ponto.domain.model.graph.GraphView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** HTTP adapter for the knowledge graph: GET /api/graph?kinds=note,card&limit=500. */
final class GraphRoutes {
    private final Function<Context, CompanyScope> service;

    GraphRoutes(Function<Context, CompanyScope> service) { this.service = service; }

    void register(Javalin app) {
        app.get("/api/graph", this::graph);
    }

    private void graph(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        Set<String> kinds = new LinkedHashSet<>();
        String kindsRaw = ctx.queryParam("kinds");
        if (kindsRaw != null && !kindsRaw.isBlank()) {
            for (String k : kindsRaw.split(",")) {
                String t = k.trim();
                if (!t.isEmpty()) kinds.add(t);
            }
        }
        int limit = 500;
        String limitRaw = ctx.queryParam("limit");
        if (limitRaw != null && !limitRaw.isBlank()) {
            try {
                limit = Integer.parseInt(limitRaw.trim());
            } catch (NumberFormatException e) {
                throw new Bad("limite inválido");
            }
        }
        ctx.json(view(svc.getGraph().execute(kinds, limit)));
    }

    /** The JSON contract of GET /api/graph (mirrored by web/src/types.ts). */
    static Map<String, Object> view(GraphView v) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> nodes = new ArrayList<>();
        for (GraphNode n : v.nodes()) nodes.add(node(n));
        List<Map<String, Object>> edges = new ArrayList<>();
        for (GraphEdge e : v.edges()) edges.add(edge(e));
        out.put("nodes", nodes);
        out.put("edges", edges);
        out.put("truncated", v.truncated());
        return out;
    }

    static Map<String, Object> node(GraphNode n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", n.key());
        m.put("kind", n.kind());
        m.put("id", n.id());
        m.put("label", n.label());
        return m;
    }

    static Map<String, Object> edge(GraphEdge e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", e.source());
        m.put("target", e.target());
        m.put("kind", e.kind());
        return m;
    }
}