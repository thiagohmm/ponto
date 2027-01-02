package ponto.domain.model;

import ponto.bootstrap.PontoApplication;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.domain.model.common.Time;
import ponto.domain.model.kanban.KanbanCard;
import ponto.domain.model.kanban.KanbanColumn;

import ponto.adapter.out.persistence.KanbanStore;

import ponto.adapter.out.persistence.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.domain.exception.Bad;
import ponto.domain.exception.Conflict;
import ponto.domain.exception.NotFound;
import ponto.TestDb;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class KanbanTest {
    @TempDir Path dir;

    private PontoApplication open(String name) {
        return new PontoApplication(TestDb.open(dir));
    }

    @Test void freshCompanyGetsDefaultColumns() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            List<KanbanColumn> cols = s.getKanbanBoard().columns();
            assertEquals(List.of("A fazer", "Em andamento", "Feito"),
                    cols.stream().map(KanbanColumn::name).toList());
            assertEquals(List.of(0, 1, 2), cols.stream().map(KanbanColumn::position).toList());
        }
    }

    @Test void columnAndCardCrudScopedByCompany() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication root = new PontoApplication(db);
            int a = root.companyId();
            int b = root.createCompany().execute("Outra", "", "", "", "").id();
            PontoApplication sa = root.forCompany(a);
            PontoApplication sb = root.forCompany(b);

            KanbanColumn col = sa.manageKanbanColumn().create("Backlog");
            KanbanCard card = sa.createKanbanCard().execute("Tarefa", "detalhe", col.id());
            assertEquals(1, sa.getKanbanBoard().cards().size());
            assertEquals(0, sb.getKanbanBoard().cards().size());
            assertThrows(NotFound.class, () -> sb.getKanbanBoard().cardById(card.id()));
            assertThrows(NotFound.class, () -> sb.manageKanbanColumn().delete(col.id()));

            sa.manageKanbanColumn().update(col.id(), "Fila", null);
            assertEquals("Fila", sa.getKanbanBoard().columns().stream().filter(c -> c.id() == col.id()).findFirst().orElseThrow().name());

            sa.deleteKanbanCard().execute(card.id());
            assertTrue(sa.getKanbanBoard().cards().isEmpty());
            sa.manageKanbanColumn().delete(col.id());
            assertTrue(sa.getKanbanBoard().columns().stream().noneMatch(c -> c.id() == col.id()));
        }
    }

    @Test void moveBetweenColumnsAndRevisionConflict() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            List<KanbanColumn> cols = s.getKanbanBoard().columns();
            int todo = cols.get(0).id();
            int doing = cols.get(1).id();

            KanbanCard a = s.createKanbanCard().execute("A", "", todo);
            KanbanCard b = s.createKanbanCard().execute("B", "", todo);
            KanbanCard c = s.createKanbanCard().execute("C", "", doing);

            KanbanCard moved = s.moveKanbanCard().execute(a.id(), doing, 0);
            assertEquals(doing, moved.columnId());
            assertEquals(0, moved.position());
            assertEquals(1, s.getKanbanBoard().cardById(c.id()).position());
            assertEquals(0, s.getKanbanBoard().cardById(b.id()).position());

            KanbanCard next = s.updateKanbanCard().execute(a.id(), "A2", "corpo", "feito X", "", "", a.revision());
            assertEquals(a.revision() + 1, next.revision());
            assertEquals("feito X", next.done());
            assertThrows(Conflict.class, () -> s.updateKanbanCard().execute(a.id(), "velho", "", "", "", "", a.revision()));
            assertEquals("A2", s.getKanbanBoard().cardById(a.id()).title());
        }
    }

    @Test void blockedCardCannotBeDoneButCanMoveAndKeepsHistory() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            List<KanbanColumn> cols = s.getKanbanBoard().columns();
            int todo = cols.get(0).id();
            int doing = cols.get(1).id();
            int done = cols.get(2).id();

            KanbanCard doneCard = s.createKanbanCard().execute("Concluído", "", done);
            assertThrows(Bad.class, () -> s.blockKanbanCard().block(doneCard.id(), "tecnico", "não pode em Feito"));

            KanbanCard card = s.createKanbanCard().execute("Parado", "", todo);
            assertThrows(Bad.class, () -> s.blockKanbanCard().block(card.id(), "nope", "motivo"));
            assertThrows(Bad.class, () -> s.blockKanbanCard().block(card.id(), "tecnico", "  "));

            KanbanCard blocked = s.blockKanbanCard().block(card.id(), "tecnico", "sem ambiente");
            assertTrue(blocked.blocked());
            assertEquals("Impedimento técnico", blocked.blocks().getFirst().kindLabel());
            assertEquals("sem ambiente", blocked.blocks().getFirst().reason());
            assertThrows(Bad.class, () -> s.blockKanbanCard().block(card.id(), "cliente", "outro"));
            assertThrows(Bad.class, () -> s.moveKanbanCard().execute(card.id(), done, 0));
            assertEquals(todo, s.getKanbanBoard().cardById(card.id()).columnId());

            KanbanCard moved = s.moveKanbanCard().execute(card.id(), doing, 0);
            assertEquals(doing, moved.columnId());

            KanbanCard other = s.createKanbanCard().execute("Outro", "", doing);
            KanbanCard reordered = s.moveKanbanCard().execute(card.id(), doing, 1);
            assertEquals(1, reordered.position());
            assertEquals(0, s.getKanbanBoard().cardById(other.id()).position());

            KanbanCard open = s.blockKanbanCard().unblock(card.id());
            assertFalse(open.blocked());
            assertEquals(1, open.blocks().size());
            assertFalse(open.blocks().getFirst().cleared().isEmpty());
            KanbanCard again = s.blockKanbanCard().block(card.id(), "cliente", "aguardando retorno");
            assertEquals(2, again.blocks().size());
            KanbanCard free = s.blockKanbanCard().unblock(card.id());
            assertEquals(2, free.blocks().size());
            assertEquals(done, s.moveKanbanCard().execute(card.id(), done, 0).columnId());
            assertEquals(2, s.getKanbanBoard().cardById(card.id()).blocks().size());
        }
    }

    @Test void deleteColumnCascadesCards() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            int col = s.manageKanbanColumn().create("Temp").id();
            s.createKanbanCard().execute("x", "", col);
            s.createKanbanCard().execute("y", "", col);
            s.manageKanbanColumn().delete(col);
            assertTrue(s.getKanbanBoard().cards().isEmpty());
            assertTrue(s.getKanbanBoard().columns().stream().noneMatch(c -> c.id() == col));
        }
    }

    @Test void defaultColumnsCannotBeDeleted() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            for (KanbanColumn col : s.getKanbanBoard().columns()) {
                assertTrue(KanbanStore.protectedColumn(col.name()));
                assertThrows(Bad.class, () -> s.manageKanbanColumn().delete(col.id()));
            }
            assertEquals(List.of("A fazer", "Em andamento", "Feito"),
                    s.getKanbanBoard().columns().stream().map(KanbanColumn::name).toList());
            KanbanColumn custom = s.manageKanbanColumn().create("Extra");
            s.manageKanbanColumn().delete(custom.id());
            assertTrue(s.getKanbanBoard().columns().stream().noneMatch(c -> c.id() == custom.id()));
        }
    }

    @Test void doneFieldPersistsAndDefaultsEmpty() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            int todo = s.getKanbanBoard().columns().getFirst().id();
            KanbanCard card = s.createKanbanCard().execute("T", "desc", todo);
            assertEquals("", card.done());
            KanbanCard next = s.updateKanbanCard().execute(card.id(), "T", "desc", "implementei X", "", "", card.revision());
            assertEquals("implementei X", next.done());
            assertEquals("implementei X", s.getKanbanBoard().cardById(card.id()).done());
        }
    }

    @Test void dueFieldPersistsValidatesAndClears() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            int todo = s.getKanbanBoard().columns().getFirst().id();
            KanbanCard card = s.createKanbanCard().execute("T", "", todo);
            assertEquals("", card.due(), "due nasce vazio");

            KanbanCard withDue = s.updateKanbanCard().execute(card.id(), "T", "", "", "2026-12-31", "", card.revision());
            assertEquals("2026-12-31", withDue.due());
            assertEquals("2026-12-31", s.getKanbanBoard().cardById(card.id()).due(), "due round-trip pelo banco");

            // Invalido -> Bad, e a revisao nao avanca.
            int rev = withDue.revision();
            assertThrows(Bad.class, () -> s.updateKanbanCard().execute(card.id(), "T", "", "", "31/12/2026", "", rev));
            assertEquals(rev, s.getKanbanBoard().cardById(card.id()).revision(), "revisão não anda em update rejeitado");

            // Vazio limpa o due.
            KanbanCard cleared = s.updateKanbanCard().execute(card.id(), "T", "", "", "", "", withDue.revision());
            assertEquals("", cleared.due());
            assertEquals("", s.getKanbanBoard().cardById(card.id()).due());

            // Conflito de revisao continua valendo com due.
            assertThrows(Conflict.class, () -> s.updateKanbanCard().execute(card.id(), "T", "", "", "2026-12-31", "", cleared.revision() - 1));
        }
    }

    @Test void projectFieldPersistsNormalizesAndClears() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            int todo = s.getKanbanBoard().columns().getFirst().id();
            KanbanCard card = s.createKanbanCard().execute("T", "", todo);
            assertEquals("", card.project(), "projeto nasce vazio");

            KanbanCard withProject = s.updateKanbanCard().execute(card.id(), "T", "", "", "", "  RAPTOR  ", card.revision());
            assertEquals("raptor", withProject.project(), "projeto é normalizado para minúsculas");
            assertEquals("raptor", s.getKanbanBoard().cardById(card.id()).project(), "projeto round-trip pelo banco");

            // Demorado demais -> Bad, e a revisao nao avanca.
            int rev = withProject.revision();
            String longName = "p".repeat(61);
            assertThrows(Bad.class, () -> s.updateKanbanCard().execute(card.id(), "T", "", "", "", longName, rev));
            assertEquals(rev, s.getKanbanBoard().cardById(card.id()).revision(), "revisão não anda em update rejeitado");

            // Vazio limpa o projeto.
            KanbanCard cleared = s.updateKanbanCard().execute(card.id(), "T", "", "", "", "", withProject.revision());
            assertEquals("", cleared.project());
            assertEquals("", s.getKanbanBoard().cardById(card.id()).project());

            // Conflito de revisao continua valendo com projeto.
            assertThrows(Conflict.class, () -> s.updateKanbanCard().execute(card.id(), "T", "", "", "", "tradenxt", cleared.revision() - 1));
        }
    }

    @Test void activityTracksMovesBlocksAndEditsPerDay() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            List<KanbanColumn> cols = s.getKanbanBoard().columns();
            int todo = cols.get(0).id();
            int doing = cols.get(1).id();
            int done = cols.get(2).id();
            LocalDate today = Time.today();

            KanbanCard card = s.createKanbanCard().execute("Update versão java", "", todo);
            assertTrue(s.getKanbanBoard().activityOn(today).isEmpty(), "criar cartão não é atividade do dia");

            s.moveKanbanCard().execute(card.id(), doing, 0);
            assertEquals(List.of("Update versão java"), s.getKanbanBoard().activityOn(today));

            // reorder inside the same column and move to A fazer generate nothing new
            KanbanCard other = s.createKanbanCard().execute("Outro", "", doing);
            s.moveKanbanCard().execute(other.id(), doing, 0);
            s.moveKanbanCard().execute(other.id(), todo, 0);
            assertEquals(List.of("Update versão java"), s.getKanbanBoard().activityOn(today));

            // block counts; repeated events dedupe by title
            s.blockKanbanCard().block(card.id(), "tecnico", "sem ambiente");
            s.blockKanbanCard().unblock(card.id());
            s.moveKanbanCard().execute(card.id(), done, 0);
            assertEquals(List.of("Update versão java"), s.getKanbanBoard().activityOn(today));

            // edit counts and snapshots the new title
            KanbanCard edited = s.updateKanbanCard().execute(other.id(), "Corrigir bug X", "corpo", "", "", "", other.revision());
            assertEquals("Corrigir bug X", edited.title());
            assertEquals(List.of("Update versão java", "Corrigir bug X"), s.getKanbanBoard().activityOn(today));

            // another day has no activity
            assertTrue(s.getKanbanBoard().activityOn(today.minusDays(1)).isEmpty());
            assertTrue(s.getKanbanBoard().activityOn(today.plusDays(1)).isEmpty());
        }
    }

    @Test void activityIsScopedByCompany() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication root = new PontoApplication(db);
            int a = root.companyId();
            int b = root.createCompany().execute("Outra", "", "", "", "").id();
            PontoApplication sa = root.forCompany(a);
            PontoApplication sb = root.forCompany(b);
            LocalDate today = Time.today();

            KanbanCard card = sa.createKanbanCard().execute("Tarefa A", "", sa.getKanbanBoard().columns().get(0).id());
            sa.moveKanbanCard().execute(card.id(), sa.getKanbanBoard().columns().get(1).id(), 0);
            assertEquals(List.of("Tarefa A"), sa.getKanbanBoard().activityOn(today));
            assertTrue(sb.getKanbanBoard().activityOn(today).isEmpty());
        }
    }

    @Test void activityPrunesRowsOlderThanFiveDays() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            List<KanbanColumn> cols = s.getKanbanBoard().columns();
            int todo = cols.get(0).id();
            int doing = cols.get(1).id();
            LocalDate today = Time.today();

            KanbanCard card = s.createKanbanCard().execute("Antiga", "", todo);
            s.moveKanbanCard().execute(card.id(), doing, 0);
            assertEquals(List.of("Antiga"), s.getKanbanBoard().activityOn(today));

            // age the event beyond the 5-day retention
            db.exec("UPDATE kanban_activity SET crea = to_char(now() - interval '6 days', 'YYYY-MM-DD HH24:MI')");
            assertTrue(s.getKanbanBoard().activityOn(today).isEmpty(), "consulta por dia não vê evento antigo");

            // any new write prunes the expired rows for good
            KanbanCard fresh = s.createKanbanCard().execute("Nova", "", todo);
            s.moveKanbanCard().execute(fresh.id(), doing, 0);
            assertEquals(List.of("Nova"), s.getKanbanBoard().activityOn(today));
            db.transaction(() -> {
            try (var q = db.conn().prepareStatement("SELECT count(*) FROM kanban_activity");
                 var rs = q.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "evento expirado foi podado");
            } catch (java.sql.SQLException e) { throw new RuntimeException(e); }
            });
        }
    }

    @Test void deletingCardRemovesItsActivity() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            int todo = s.getKanbanBoard().columns().get(0).id();
            int doing = s.getKanbanBoard().columns().get(1).id();
            KanbanCard card = s.createKanbanCard().execute("Some", "", todo);
            s.moveKanbanCard().execute(card.id(), doing, 0);
            assertEquals(List.of("Some"), s.getKanbanBoard().activityOn(Time.today()));
            s.deleteKanbanCard().execute(card.id());
            assertTrue(s.getKanbanBoard().activityOn(Time.today()).isEmpty());
        }
    }

    @Test void reorderColumnsByPosition() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            KanbanColumn extra = s.manageKanbanColumn().create("Extra");
            List<KanbanColumn> before = s.getKanbanBoard().columns();
            assertEquals(List.of("A fazer", "Em andamento", "Feito", "Extra"),
                    before.stream().map(KanbanColumn::name).toList());

            s.manageKanbanColumn().update(extra.id(), null, 1);
            assertEquals(List.of("A fazer", "Extra", "Em andamento", "Feito"),
                    s.getKanbanBoard().columns().stream().map(KanbanColumn::name).toList());
            assertEquals(List.of(0, 1, 2, 3),
                    s.getKanbanBoard().columns().stream().map(KanbanColumn::position).toList());

            int doing = s.getKanbanBoard().columns().stream()
                    .filter(c -> c.name().equals("Em andamento")).findFirst().orElseThrow().id();
            s.manageKanbanColumn().update(doing, null, 0);
            assertEquals(List.of("Em andamento", "A fazer", "Extra", "Feito"),
                    s.getKanbanBoard().columns().stream().map(KanbanColumn::name).toList());
        }
    }
}
