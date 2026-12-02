package ponto.adapter.in.web;

import io.javalin.Javalin;
import io.javalin.http.Context;
import ponto.application.port.in.CompanyScope;
import ponto.domain.model.JustSuggestion;
import ponto.domain.model.TagRef;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Optional AI suggestions — delegates exclusively to inbound ports. */
final class AssistRoutes {
    private final CompanyScope scope;

    AssistRoutes(CompanyScope scope) { this.scope = scope; }

    void register(Javalin app) {
        app.get("/api/assist/status", this::status);
        app.post("/api/assist/note-tags", this::noteTags);
        app.post("/api/assist/just", this::just);
    }

    private void status(Context ctx) {
        ctx.json(scope.getAssistStatus().execute());
    }

    private void noteTags(Context ctx) {
        NoteTagsReq r = ctx.bodyAsClass(NoteTagsReq.class);
        List<TagRef> tags = new ArrayList<>();
        if (r.tags() != null) {
            for (TagIn t : r.tags()) {
                if (t == null || t.id() == null || t.name() == null) continue;
                tags.add(new TagRef(t.id(), t.name()));
            }
        }
        List<Integer> ids = scope.suggestNoteTags().execute(nz(r.title()), nz(r.body()), tags);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tagIds", ids);
        ctx.json(out);
    }

    private void just(Context ctx) {
        JustReq r = ctx.bodyAsClass(JustReq.class);
        JustSuggestion s = scope.suggestJustification().execute(nz(r.text()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("category", s.category());
        out.put("phrases", s.phrases() == null ? List.of() : s.phrases());
        ctx.json(out);
    }

    private static String nz(String s) { return s == null ? "" : s; }

    record TagIn(Integer id, String name) { }
    record NoteTagsReq(String title, String body, List<TagIn> tags) { }
    record JustReq(String text) { }
}
