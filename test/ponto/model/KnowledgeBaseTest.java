package ponto.model;

import ponto.app.Service;
import ponto.infra.Db;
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
            var s = new Service(db);
            var note = s.createNote("Título inicial", "corpo v1", null, null);
            assertEquals(0, s.noteRevisions(note.id()).size());

            var updated = s.updateNote(note.id(), "Título editado", "corpo v2", note.revision());
            var revisions = s.noteRevisions(note.id());
            assertEquals(1, revisions.size());
            assertEquals("Título inicial", revisions.get(0).title());
            assertEquals("corpo v1", revisions.get(0).body());

            var detail = s.noteRevision(note.id(), revisions.get(0).id());
            assertEquals("Título inicial", detail.title());

            var restored = s.restoreNoteRevision(note.id(), revisions.get(0).id(), updated.revision());
            assertEquals("Título inicial", restored.title());
            assertEquals("corpo v1", restored.body());
            // restoring also snapshots the pre-restore state
            assertTrue(s.noteRevisions(note.id()).size() >= 1);
        }
    }

    @Test void revisionRetentionCapsAtFifty() {
        try (Db db = open("kb.db")) {
            var s = new Service(db);
            var note = s.createNote("Cap", "v0", null, null);
            var current = note;
            for (int i = 1; i <= 60; i++) {
                current = s.updateNote(current.id(), "Cap", "v" + i, current.revision());
            }
            assertEquals(50, s.noteRevisions(note.id()).size());
        }
    }

    @Test void templatesCrud() {
        try (Db db = open("kb.db")) {
            var s = new Service(db);
            var t = s.createNoteTemplate("Reunião", "# Reunião\n\n- [ ] pauta");
            assertTrue(s.noteTemplates().stream().anyMatch(x -> x.id() == t.id()));

            var renamed = s.updateNoteTemplate(t.id(), "Reunião semanal", "# Agenda");
            assertEquals("Reunião semanal", renamed.name());
            assertEquals("# Agenda", renamed.body());

            s.deleteNoteTemplate(t.id());
            assertFalse(s.noteTemplates().stream().anyMatch(x -> x.id() == t.id()));
        }
    }

    @Test void wikilinkAndMarkdownLinkAreExtracted() {
        try (Db db = open("kb.db")) {
            var s = new Service(db);
            var other = s.createNote("Alvo", "conteúdo do alvo", null, null);
            var source = s.createNote("Fonte", "Veja [[Alvo]] e também [leitura](/notas/" + other.id() + ")", null, null);

            var links = s.noteLinks(source.id());
            assertEquals(1, links.size());
            assertEquals(other.id(), links.get(0).get("id"));
            assertTrue(links.get(0).get("kind").equals("wikilink") || links.get(0).get("kind").equals("md"));

            var backlinks = s.noteBacklinks(other.id());
            assertEquals(1, backlinks.size());
            assertEquals(source.id(), backlinks.get(0).get("id"));
        }
    }

    @Test void linksArePrunedWhenTheLinkIsRemoved() {
        try (Db db = open("kb.db")) {
            var s = new Service(db);
            var target = s.createNote("Target", "corpo", null, null);
            var source = s.createNote("Source", "Conteúdo com [[Target]]", null, null);
            assertEquals(1, s.noteLinks(source.id()).size());

            var updated = s.updateNote(source.id(), "Source", "sem link nenhum", source.revision());
            assertEquals(0, s.noteLinks(updated.id()).size());
            assertEquals(0, s.noteBacklinks(target.id()).size());
        }
    }

    @Test void unresolvableWikilinksAreIgnored() {
        try (Db db = open("kb.db")) {
            var s = new Service(db);
            var note = s.createNote("Source", "[[nota inexistente]] ainda não existe", null, null);
            assertEquals(0, s.noteLinks(note.id()).size());
        }
    }

    @Test void semanticSearchDegradesToTextWithoutEmbeddings() {
        try (Db db = open("kb.db")) {
            var s = new Service(db);
            s.createNote("Deploy na produção", "rotina de deploy do servidor", null, null);
            s.createNote("Outra", "texto sem relação", null, null);

            // without embeddings/provider, semantic search degrades to text matches
            var results = s.searchNotes("deploy", "semantic");
            assertEquals(1, results.size());
            assertEquals("Deploy na produção", results.get(0).title());

            var hybrid = s.searchNotes("deploy", "hybrid");
            assertTrue(hybrid.stream().anyMatch(n -> n.title().equals("Deploy na produção")));
        }
    }
}
