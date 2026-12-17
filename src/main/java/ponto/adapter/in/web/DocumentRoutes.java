package ponto.adapter.in.web;

import static ponto.adapter.in.web.TextUtil.nz;

import ponto.application.port.in.CompanyScope;

import ponto.domain.exception.Bad;
import ponto.domain.exception.Problema;
import ponto.domain.model.documents.DocFile;
import ponto.domain.model.documents.DocTag;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** HTTP adapter for the documents section: files, previews and document tags. */
final class DocumentRoutes {
    private final Function<Context, CompanyScope> service;
    DocumentRoutes(Function<Context, CompanyScope> service) { this.service = service; }
    void register(Javalin app) {
        app.get("/api/documents", this::list);
        app.post("/api/documents", this::upload);
        app.get("/api/documents/{id}/download", this::download);
        app.put("/api/documents/{id}", this::rename);
        app.put("/api/documents/{id}/tags", this::setTags);
        app.delete("/api/documents/{id}", this::remove);
        app.get("/api/document-tags", this::tagList);
        app.post("/api/document-tags", this::tagCreate);
        app.put("/api/document-tags/{id}", this::tagUpdate);
        app.delete("/api/document-tags/{id}", this::tagDelete);
    }

    private void list(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        String q = ctx.queryParam("q");
        String tag = ctx.queryParam("tag");
        Integer tagId = null;
        if (tag != null && !tag.isBlank()) {
            try { tagId = Integer.parseInt(tag.trim()); }
            catch (NumberFormatException e) { throw new Bad("tag inválida"); }
        }
        List<DocFile> docs = svc.listDocuments().list(q, tagId);
        List<Integer> ids = docs.stream().map(DocFile::id).toList();
        Map<Integer, String> states = svc.listDocuments().statesFor(ids);
        Map<Integer, List<DocTag>> tags = svc.listDocuments().tagsFor(ids);
        List<Map<String, Object>> out = docs.stream().map(d -> {
            Map<String, Object> json = Json.json(d);
            json.put("state", states.getOrDefault(d.id(), "ready"));
            json.put("tags", tags.getOrDefault(d.id(), List.of()).stream().map(Json::json).toList());
            return json;
        }).toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("total", docs.size());
        body.put("documents", out);
        body.put("tags", svc.manageDocTags().list().stream().map(Json::json).toList());
        ctx.json(body);
    }

    private void upload(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        var up = ctx.uploadedFile("file");
        if (up == null || up.filename() == null || up.filename().isBlank())
            throw new Bad("arquivo: envie o campo multipart 'file'");
        long limit = svc.getStorageStatus().maxDocumentBytes();
        if (up.size() > limit) throw new io.javalin.http.HttpResponseException(413, "Arquivo maior que o limite de upload.");
        if (up.size() == 0) throw new Bad("arquivo: arquivo vazio");
        DocFile f;
        try {
            f = svc.manageDocuments().add(up.filename(), up.contentType(), up.content().readNBytes((int) limit + 1));
        } catch (java.io.IOException e) {
            throw new Problema("arquivo: " + e.getMessage());
        }
        var json = Json.json(f);
        json.put("state", svc.listDocuments().state(f.id()));
        json.put("tags", List.of());
        ctx.status(HttpStatus.CREATED).json(json);
    }

    private void download(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        DocFile f = svc.listDocuments().byId(id);
        byte[] data = svc.downloadDocument().download(id);
        String name = f.name().replace("\"", "");
        String enc = java.net.URLEncoder.encode(name, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
        StringBuilder disp = new StringBuilder("attachment");
        if (!name.equals(enc)) {
            disp.append("; filename=\"")
                .append(name.replaceAll("[^\\u0020-\\u007E]", "_"))
                .append("\"; filename*=UTF-8''").append(enc);
        } else {
            disp.append("; filename=\"").append(name).append("\"");
        }
        ctx.contentType(f.ctype().isBlank() ? "application/octet-stream" : f.ctype());
        ctx.header("Content-Disposition", disp.toString());
        ctx.result(data);
    }

    private void rename(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        DocReq r = ctx.bodyAsClass(DocReq.class);
        DocFile f = svc.manageDocuments().rename(id, r == null ? null : r.name());
        var json = Json.json(f);
        json.put("state", svc.listDocuments().state(f.id()));
        ctx.json(json);
    }

    private void setTags(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        DocReq r = ctx.bodyAsClass(DocReq.class);
        DocFile f = svc.manageDocTags().setTags(id, r == null ? null : r.tagIds());
        var json = Json.json(f);
        json.put("state", svc.listDocuments().state(f.id()));
        json.put("tags", svc.listDocuments().tagsFor(List.of(f.id())).getOrDefault(f.id(), List.of()).stream().map(Json::json).toList());
        ctx.json(json);
    }

    private void remove(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        svc.manageDocuments().remove(id);
        ctx.json(Map.of("ok", true, "id", id));
    }

    private void tagList(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        ctx.json(Map.of("tags", svc.manageDocTags().list().stream().map(Json::json).toList()));
    }

    private void tagCreate(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        TagReq r = ctx.bodyAsClass(TagReq.class);
        ctx.status(HttpStatus.CREATED).json(Json.json(svc.manageDocTags().create(nz(r == null ? null : r.name()),
                r == null ? null : r.color())));
    }

    private void tagUpdate(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        TagReq r = ctx.bodyAsClass(TagReq.class);
        ctx.json(Json.json(svc.manageDocTags().rename(id, r == null ? null : r.name(), r == null ? null : r.color())));
    }

    private void tagDelete(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        svc.manageDocTags().delete(id);
        ctx.json(Map.of("ok", true, "id", id));
    }

    record DocReq(String name, List<Integer> tagIds) { }
    record TagReq(String name, String color) { }
}