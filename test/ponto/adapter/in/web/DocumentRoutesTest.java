package ponto.adapter.in.web;

import ponto.TestDb;
import ponto.adapter.out.persistence.Db;
import ponto.bootstrap.PontoApplication;
import ponto.domain.model.documents.DocFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** HTTP-level multi-tenant checks for the documents section. */
class DocumentRoutesTest {
    @TempDir Path dir;
    private final HttpClient client = HttpClient.newHttpClient();
    private String base;
    private Map<?,?> json(String body) { return new Json3().fromJsonString(body, Map.class); }

    @Test void documentsAreIsolatedPerCompanyOverTheWire() throws Exception {
        // Fake store em memória (sem MinIO): upload real via fila.
        Map<String, byte[]> data = new java.util.concurrent.ConcurrentHashMap<>();
        var fakeStore = new ponto.application.port.out.ObjectStorePort() {
            public boolean up() { return true; }
            public void ensureBucket() { }
            public void put(String key, byte[] bytes, String type) { data.put(key, bytes); }
            public byte[] get(String key) { return data.get(key); }
            public void delete(String key) { data.remove(key); }
        };
        try (Db db = TestDb.open(dir)) {
            PontoApplication root = new PontoApplication(db);
            root.filesForTest(fakeStore);
            int a = root.companyId();
            int b = root.createCompany().execute("Empresa B", "", "", "", "").id();
            // Sem bucket: upload não configurado — mas listagem e isolamento funcionam.
            var app = new Web(root, 0).application().start("127.0.0.1", 0);
            base = "http://127.0.0.1:" + app.port();
            try {
                // A empresa A cria um documento pela aplicação; a B não o enxerga.
                var doc = root.forCompany(a).manageDocuments().add("relatório.pdf", "application/pdf", "%PDF-fake".getBytes());
                assertEquals("ready", root.forCompany(a).listDocuments().state(doc.id()));

                // B lista vazio, e B recebe 404 ao baixar/renomear/excluir o doc de A.
                var bList = get("/api/documents?companyId=" + b);
                assertEquals(0, ((Number) json(bList).get("total")).intValue());
                var bDl = client.send(HttpRequest.newBuilder(URI.create(base + "/api/documents/" + doc.id() + "/download?companyId=" + b)).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(404, bDl.statusCode());
                var bDel = client.send(HttpRequest.newBuilder(URI.create(base + "/api/documents/" + doc.id() + "?companyId=" + b)).DELETE().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(404, bDel.statusCode());
                var bTags = get("/api/document-tags?companyId=" + b);
                assertTrue(((List<?>) json(bTags).get("tags")).isEmpty());

                // A lista o documento com o estado ready.
                var aList = json(get("/api/documents?companyId=" + a));
                assertEquals(1, ((Number) aList.get("total")).intValue());
                var first = ((List<?>) aList.get("documents")).getFirst();
                assertEquals("relatório.pdf", ((Map<?,?>) first).get("name"));
                assertEquals("ready", ((Map<?,?>) first).get("state"));

                // Tag de A não vaza para a lista de tags de B.
                var fiscal = root.forCompany(a).manageDocTags().create("Fiscal", "#ff9500");
                root.forCompany(a).manageDocTags().setTags(doc.id(), List.of(fiscal.id()));
                var bTagsAfter = get("/api/document-tags?companyId=" + b);
                assertTrue(((List<?>) json(bTagsAfter).get("tags")).isEmpty());

                // ?tag=xyz inválido -> 400 (Bad).
                var badTag = get("/api/documents?companyId=" + a + "&tag=xyz");
                assertTrue(badTag.contains("tag"));

                // Tag de A aparece em ?tag= para A.
                var filtered = json(get("/api/documents?companyId=" + a + "&tag=" + fiscal.id()));
                assertEquals(1, ((Number) filtered.get("total")).intValue());
            } finally { app.stop(); }
        }
    }

    private String get(String path) throws Exception {
        var r = client.send(HttpRequest.newBuilder(URI.create(base + path)).build(), HttpResponse.BodyHandlers.ofString());
        return r.body();
    }
}