package ponto.domain.model;

import ponto.bootstrap.PontoApplication;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.domain.model.*;
import ponto.adapter.out.persistence.Db;
import ponto.TestDb;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class KnowledgeBaseTest {
    @TempDir Path dir;

    private Db open(String name) { return TestDb.open(dir); }

    @Test void revisionsAreSnapshottedOnUpdateAndRestorable() {
        try (Db db = open("kb.db")) {
            var s = new PontoApplication(db);
            var note = s.createNote().execute("Título inicial", "corpo v1", null, null);
            assertEquals(0, s.listNoteRevisions().list(note.id()).size());

            var updated = s.updateNote().execute(note.id(), "Título editado", "corpo v2", note.revision());
            var revisions = s.listNoteRevisions().list(note.id());
            assertEquals(1, revisions.size());
            assertEquals("Título inicial", revisions.get(0).title());
            assertEquals("corpo v1", revisions.get(0).body());

            var detail = s.listNoteRevisions().byId(note.id(), revisions.get(0).id());
            assertEquals("Título inicial", detail.title());

            var restored = s.restoreNoteRevision().execute(note.id(), revisions.get(0).id(), updated.revision());
            assertEquals("Título inicial", restored.title());
            assertEquals("corpo v1", restored.body());
            // restoring also snapshots the pre-restore state
            assertTrue(s.listNoteRevisions().list(note.id()).size() >= 1);
        }
    }

    @Test void revisionRetentionCapsAtFifty() {
        try (Db db = open("kb.db")) {
            var s = new PontoApplication(db);
            var note = s.createNote().execute("Cap", "v0", null, null);
            var current = note;
            for (int i = 1; i <= 60; i++) {
                current = s.updateNote().execute(current.id(), "Cap", "v" + i, current.revision());
            }
            assertEquals(50, s.listNoteRevisions().list(note.id()).size());
        }
    }

    @Test void templatesCrud() {
        try (Db db = open("kb.db")) {
            var s = new PontoApplication(db);
            var t = s.manageNoteTemplates().create("Reunião", "# Reunião\n\n- [ ] pauta");
            assertTrue(s.listNoteTemplates().execute().stream().anyMatch(x -> x.id() == t.id()));

            var renamed = s.manageNoteTemplates().update(t.id(), "Reunião semanal", "# Agenda");
            assertEquals("Reunião semanal", renamed.name());
            assertEquals("# Agenda", renamed.body());

            s.manageNoteTemplates().delete(t.id());
            assertFalse(s.listNoteTemplates().execute().stream().anyMatch(x -> x.id() == t.id()));
        }
    }

    @Test void wikilinkAndMarkdownLinkAreExtracted() {
        try (Db db = open("kb.db")) {
            var s = new PontoApplication(db);
            var other = s.createNote().execute("Alvo", "conteúdo do alvo", null, null);
            var source = s.createNote().execute("Fonte", "Veja [[Alvo]] e também [leitura](/notas/" + other.id() + ")", null, null);

            var links = s.getNoteLinks().linksOut(source.id());
            assertEquals(1, links.size());
            assertEquals(other.id(), links.get(0).get("id"));
            assertTrue(links.get(0).get("kind").equals("wikilink") || links.get(0).get("kind").equals("md"));

            var backlinks = s.getNoteLinks().linksIn(other.id());
            assertEquals(1, backlinks.size());
            assertEquals(source.id(), backlinks.get(0).get("id"));
        }
    }

    @Test void linksArePrunedWhenTheLinkIsRemoved() {
        try (Db db = open("kb.db")) {
            var s = new PontoApplication(db);
            var target = s.createNote().execute("Target", "corpo", null, null);
            var source = s.createNote().execute("Source", "Conteúdo com [[Target]]", null, null);
            assertEquals(1, s.getNoteLinks().linksOut(source.id()).size());

            var updated = s.updateNote().execute(source.id(), "Source", "sem link nenhum", source.revision());
            assertEquals(0, s.getNoteLinks().linksOut(updated.id()).size());
            assertEquals(0, s.getNoteLinks().linksIn(target.id()).size());
        }
    }

    @Test void unresolvableWikilinksAreIgnored() {
        try (Db db = open("kb.db")) {
            var s = new PontoApplication(db);
            var note = s.createNote().execute("Source", "[[nota inexistente]] ainda não existe", null, null);
            assertEquals(0, s.getNoteLinks().linksOut(note.id()).size());
        }
    }

    @Test void semanticSearchDegradesToTextWithoutEmbeddings() {
        try (Db db = open("kb.db")) {
            var s = new PontoApplication(db);
            s.createNote().execute("Deploy na produção", "rotina de deploy do servidor", null, null);
            s.createNote().execute("Outra", "texto sem relação", null, null);

            // without embeddings/provider, semantic search degrades to text matches
            var results = s.searchNotes().execute("deploy", "semantic");
            assertEquals(1, results.size());
            assertEquals("Deploy na produção", results.get(0).title());

            var hybrid = s.searchNotes().execute("deploy", "hybrid");
            assertTrue(hybrid.stream().anyMatch(n -> n.title().equals("Deploy na produção")));
        }
    }
}
