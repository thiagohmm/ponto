package ponto.domain.model;

import ponto.domain.model.documents.DocTag;

import ponto.TestDb;
import ponto.adapter.out.persistence.Db;
import ponto.adapter.out.persistence.Files;
import ponto.application.port.out.ObjectStorePort;
import ponto.bootstrap.PontoApplication;
import ponto.domain.exception.Problema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

/** Round-trip da seção Documentos: mesmo bucket MinIO, chaves próprias, tags independentes. */
class DocumentsTest {
    @TempDir Path dir;

    static class Store implements ObjectStorePort {
        final Map<String, byte[]> data = new ConcurrentHashMap<>();
        volatile boolean fail;
        public boolean up() { return !fail; }
        public void ensureBucket() { check(); }
        public void put(String key, byte[] bytes, String type) { check(); data.put(key, bytes); }
        public byte[] get(String key) { check(); return data.get(key); }
        public void delete(String key) { check(); data.remove(key); }
        private void check() { if (fail) throw new Problema("offline"); }
    }

    @Test void documentRoundTripWithItsOwnKeysAndTags() {
        Store store = new Store();
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            Files files = s.filesForTest(store);
            var doc = s.manageDocuments().add("relatório anual.pdf", "application/pdf", "pdf-bytes".getBytes());
            assertEquals("ready", s.listDocuments().state(doc.id()));
            assertEquals(1, s.listDocuments().list(null, null).size());
            assertArrayEquals("pdf-bytes".getBytes(), s.downloadDocument().download(doc.id()));
            // A chave vive no prefixo doc/ — nada em nota ou kanban é tocado.
            String onlyKey = store.data.keySet().stream().findFirst().orElse("");
            assertTrue(onlyKey.startsWith("doc/"), "chave esperada sob doc/: " + onlyKey);

            // Notas seguem intactas: anexo de nota não vira documento e vice-versa.
            int note = s.createNote().execute("nota", "").id();
            files.add(db.company(), note, "anexo.txt", "text/plain", "abc".getBytes());
            assertEquals(1, s.listDocuments().list(null, null).size());
            assertEquals(1, files.list(db.company(), note).size());

            // Renomear preserva a chave (o objeto no bucket não muda de lugar).
            var renamed = s.manageDocuments().rename(doc.id(), "novo nome.pdf");
            assertEquals("novo nome.pdf", renamed.name());
            assertEquals(doc.key(), renamed.key());
            assertTrue(store.data.containsKey(doc.key()));

            // Tags próprias, por empresa; filtro por tag e busca por nome funcionam.
            var fiscal = s.manageDocTags().create("Fiscal", "#ff9500");
            var contrato = s.manageDocTags().create("Contrato", "#34c759");
            assertThrows(ponto.domain.exception.Bad.class, () -> s.manageDocTags().create("fiscal", "#000000"));
            assertEquals(2, s.manageDocTags().list().size());
            var tagged = s.manageDocTags().setTags(doc.id(), List.of(fiscal.id()));
            assertEquals(List.of("Fiscal"),
                    s.listDocuments().tagsFor(List.of(tagged.id())).get(tagged.id()).stream().map(DocTag::name).toList());
            assertEquals(1, s.listDocuments().list(null, fiscal.id()).size());
            assertEquals(0, s.listDocuments().list(null, contrato.id()).size());
            assertEquals(1, s.listDocuments().list("novo nome", null).size());
            assertEquals(0, s.listDocuments().list("inexistente", null).size());

            // Empresa segunda não enxerga nem remove os documentos da primeira.
            int other = s.createCompany().execute("Outra", "", "", "", "").id();
            var root2 = s.forCompany(other);
            assertEquals(0, root2.listDocuments().list(null, null).size());
            assertThrows(Problema.class, () -> root2.downloadDocument().download(doc.id()));
            assertThrows(Problema.class, () -> root2.manageDocuments().remove(doc.id()));
            assertEquals(1, s.listDocuments().list(null, null).size());

            // Excluir o documento remove o objeto do bucket junto (fila é assíncrona; reconcile força).
            s.manageDocuments().remove(doc.id());
            files.reconcile();
            assertFalse(store.data.containsKey(doc.key()));
            assertTrue(store.data.keySet().stream().allMatch(k -> k.startsWith("note-")));
            assertEquals(0, files.pending());
        }
    }

    @Test void failedDocumentUploadStaysVisibleAndRetriesThroughTheQueue() {
        String url = TestDb.freshUrl();
        Store store = new Store();
        store.fail = true;
        int docId;
        try (Db db = Db.open(dir, url)) {
            var s = new PontoApplication(db);
            s.filesForTest(store);
            // Como nos anexos: o upload pendente fica visível e a fila tenta de novo.
            assertThrows(ponto.domain.exception.StorageFailure.class, () -> s.manageDocuments().add("contrato.docx",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "x".getBytes()));
            docId = s.listDocuments().list(null, null).getFirst().id();
            assertEquals("failed", s.listDocuments().state(docId));
        }
        store.fail = false;
        try (Db db = Db.open(dir, url)) {
            var s = new PontoApplication(db);
            Files files = s.filesForTest(store);
            files.retry();
            files.reconcile();
            assertEquals("ready", s.listDocuments().state(docId));
            assertArrayEquals("x".getBytes(), s.downloadDocument().download(docId));
        }
    }
}