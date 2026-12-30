package ponto.adapter.in.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.TestDb;
import ponto.adapter.out.persistence.Db;
import ponto.bootstrap.PontoApplication;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** HTTP contract of GET /api/graph: kinds CSV, clamp, isolamento por empresa e arestas cruzadas. */
class GraphRoutesTest {
    @TempDir Path dir;
    private final HttpClient client = HttpClient.newHttpClient();
    private String base;

    private Map<?, ?> json(String body) { return new Json3().fromJsonString(body, Map.class); }

    @Test void graphServesNodesEdgesKindsClampAndIsolation() throws Exception {
        // Fake store em memória (sem MinIO), como em DocumentRoutesTest.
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
            var appA = root.forCompany(a);

            // Nota A linka para Nota B via wikilink.
            var noteB = appA.createNote().execute("Nota B", "corpo B");
            var noteA = appA.createNote().execute("Nota A", "veja [[Nota B]]");
            // Cartão de kanban.
            int columnId = appA.getKanbanBoard().columns().getFirst().id();
            var card = appA.createKanbanCard().execute("Cartão um", "", columnId);
            // Chamado referenciando nota e cartão.
            var ticket = appA.createTicket().execute("T-1", "Chamado um", "http://exemplo", "aberto",
                    "sistema", "2026-12-01", "", noteA.id(), card.id());
            // Documento com tag.
            var doc = appA.manageDocuments().add("manual.pdf", "application/pdf", "%PDF".getBytes());
            var docTag = appA.manageDocTags().create("Fiscal", "#ff9500");
            appA.manageDocTags().setTags(doc.id(), List.of(docTag.id()));

            var app = new Web(root, 0).application().start("127.0.0.1", 0);
            base = "http://127.0.0.1:" + app.port();
            try {
                // Grafo completo: todos os kinds e as arestas esperadas.
                var full = json(get("/api/graph?companyId=" + a));
                var nodes = (List<?>) full.get("nodes");
                var edges = (List<?>) full.get("edges");
                assertFalse((Boolean) full.get("truncated"));
                var keys = nodes.stream().map(o -> (String) ((Map<?, ?>) o).get("key")).toList();
                assertTrue(keys.contains("note:" + noteA.id()));
                assertTrue(keys.contains("note:" + noteB.id()));
                assertTrue(keys.contains("card:" + card.id()));
                assertTrue(keys.contains("ticket:" + ticket.id()));
                assertTrue(keys.contains("doc:" + doc.id()));
                assertTrue(keys.contains("doc-tag:" + docTag.id()));
                var edgeSigs = edges.stream().map(o -> {
                    Map<?, ?> m = (Map<?, ?>) o;
                    return m.get("source") + "->" + m.get("target") + " (" + m.get("kind") + ")";
                }).toList();
                assertTrue(edgeSigs.contains("note:" + noteA.id() + "->note:" + noteB.id() + " (wikilink)"));
                assertTrue(edgeSigs.contains("ticket:" + ticket.id() + "->note:" + noteA.id() + " (ticket-note)"));
                assertTrue(edgeSigs.contains("ticket:" + ticket.id() + "->card:" + card.id() + " (ticket-card)"));
                assertTrue(edgeSigs.contains("doc:" + doc.id() + "->doc-tag:" + docTag.id() + " (doc-tag)"));

                // kinds CSV filtra nós; arestas órfãs somem.
                var onlyNotes = json(get("/api/graph?companyId=" + a + "&kinds=note"));
                assertEquals(2, ((List<?>) onlyNotes.get("nodes")).size());
                for (Object o : (List<?>) onlyNotes.get("edges")) {
                    assertTrue(((String) ((Map<?, ?>) o).get("source")).startsWith("note:"));
                    assertTrue(((String) ((Map<?, ?>) o).get("target")).startsWith("note:"));
                }

                // Kind inválido e limite não numérico -> 400.
                assertEquals(400, getStatus("/api/graph?companyId=" + a + "&kinds=repo"));
                assertEquals(400, getStatus("/api/graph?companyId=" + a + "&limit=abc"));

                // Clamp: limite abaixo do mínimo sobe para 50; truncamento avisado.
                for (int i = 1; i <= 55; i++) appA.createNote().execute("Volume " + i, "");
                var clamped = json(get("/api/graph?companyId=" + a + "&kinds=note&limit=10"));
                assertEquals(50, ((List<?>) clamped.get("nodes")).size());
                assertTrue((Boolean) clamped.get("truncated"));
                // Limite ≤ 0 cai no default de 500: tudo cabe, sem truncamento.
                var whole = json(get("/api/graph?companyId=" + a + "&kinds=note&limit=0"));
                assertEquals(57, ((List<?>) whole.get("nodes")).size());
                assertFalse((Boolean) whole.get("truncated"));

                // Isolamento: a empresa B não enxerga nada da A.
                var bGraph = json(get("/api/graph?companyId=" + b));
                assertTrue(((List<?>) bGraph.get("nodes")).isEmpty());
                assertTrue(((List<?>) bGraph.get("edges")).isEmpty());
            } finally { app.stop(); }
        }
    }

    private String get(String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(base + path)).build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    private int getStatus(String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(base + path)).build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }
}