package ponto.domain.model;

import ponto.domain.model.kanban.KanbanCard;
import ponto.domain.model.kanban.KanbanColumn;
import ponto.domain.model.notes.Note;
import ponto.domain.model.tickets.SupportTicket;
import ponto.domain.model.tickets.SupportTicketRules;
import ponto.domain.model.tickets.SupportTicketStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.TestDb;
import ponto.adapter.out.persistence.Db;
import ponto.adapter.out.persistence.Migrations;
import ponto.bootstrap.PontoApplication;
import ponto.domain.exception.Bad;
import ponto.domain.exception.Conflict;
import ponto.domain.exception.NotFound;
import ponto.domain.exception.Problema;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SupportTicketsTest {
    @TempDir Path dir;

    @Test void pureValidationRulesRejectInvalidInputs() {
        assertThrows(Bad.class, () -> SupportTicketRules.normalizeTitle("   "));
        assertThrows(Bad.class, () -> SupportTicketRules.normalizeUrl(""));
        assertThrows(Bad.class, () -> SupportTicketRules.normalizeUrl("javascript:alert(1)"));
        assertThrows(Bad.class, () -> SupportTicketRules.normalizeUrl("ftp://example.com/1"));
        assertThrows(Bad.class, () -> SupportTicketRules.normalizeUrl("https://"));
        assertThrows(Bad.class, () -> SupportTicketStatus.fromCode("invalido"));
        assertThrows(Bad.class, () -> SupportTicketRules.parseOpenedAt("nao-e-data", LocalDate.of(2026, 5, 1)));

        assertEquals("https://jira.local/browse/INC-42",
                SupportTicketRules.normalizeUrl("  https://jira.local/browse/INC-42  "));
        assertEquals(LocalDate.of(2026, 5, 10),
                SupportTicketRules.parseOpenedAt("10/05/2026", LocalDate.of(2026, 5, 1)));
        assertEquals(LocalDate.of(2026, 5, 1),
                SupportTicketRules.parseOpenedAt("", LocalDate.of(2026, 5, 1)));
    }

    @Test void crudFiltersOrderingAndCompanyIsolation() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication root = new PontoApplication(db);
            int a = root.companyId();
            int b = root.createCompany().execute("Outra", "", "", "", "").id();
            PontoApplication sa = root.forCompany(a);
            PontoApplication sb = root.forCompany(b);

            SupportTicket closed = sa.createTicket().execute(
                    "INC-100", "Acesso VPN resolvido", "https://suporte.empresa.com/INC-100",
                    "resolvido", "TI", "2026-12-03", "Liberado", null, null);
            SupportTicket open = sa.createTicket().execute(
                    "INC-101", "Erro ao emitir NF", "https://jira.empresa.com/browse/INC-101",
                    "aberto", "Jira", "2026-12-01", "Aguardando retorno do fiscal", null, null);

            // Ativos aparecem antes dos finalizados mesmo tendo opened_at anterior
            List<SupportTicket> allA = sa.listTickets().list(null, null, null);
            assertEquals(List.of(open.id(), closed.id()), allA.stream().map(SupportTicket::id).toList());
            assertEquals(List.of("Jira", "TI"), sa.listTickets().systems());

            // Filtros por status, sistema e busca textual
            assertEquals(1, sa.listTickets().list(null, SupportTicketStatus.ABERTO, null).size());
            assertEquals(1, sa.listTickets().list(null, null, "ti").size());
            assertEquals(1, sa.listTickets().list("fiscal", null, null).size());
            assertEquals(1, sa.listTickets().list("INC-101", null, null).size());

            // Isolamento entre empresas
            assertTrue(sb.listTickets().list(null, null, null).isEmpty());
            assertThrows(NotFound.class, () -> sb.listTickets().byId(open.id()));
            assertThrows(NotFound.class, () -> sb.deleteTicket().execute(open.id()));

            // Concorrência otimista na atualização e mudança rápida de status
            SupportTicket moved = sa.updateTicket().changeStatus(open.id(), "aguardando", open.revision());
            assertEquals(SupportTicketStatus.AGUARDANDO, moved.status());
            assertEquals(open.revision() + 1, moved.revision());
            assertThrows(Conflict.class, () ->
                    sa.updateTicket().changeStatus(open.id(), "fechado", open.revision()));

            SupportTicket edited = sa.updateTicket().execute(
                    open.id(), "INC-101", "Erro ao emitir NF (urgente)",
                    "https://jira.empresa.com/browse/INC-101", "em_andamento",
                    "Jira", "2026-12-02", "Escalonado", null, null, moved.revision());
            assertEquals("Erro ao emitir NF (urgente)", edited.title());
            assertEquals(LocalDate.of(2026, 12, 2), edited.openedAt());
            assertEquals(moved.revision() + 1, edited.revision());

            sa.deleteTicket().execute(open.id());
            assertEquals(1, sa.listTickets().list(null, null, null).size());
        }
    }

    @Test void archivedTicketsOnlyAppearBehindTheArchivedFilter() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication root = new PontoApplication(db);
            PontoApplication sa = root.forCompany(root.companyId());

            SupportTicket active = sa.createTicket().execute(
                    "INC-300", "Impressora da sala 3", "https://suporte.local/300",
                    "aberto", "TI", "2026-12-03", "", null, null);
            SupportTicket done = sa.createTicket().execute(
                    "INC-301", "Acesso ao share", "https://suporte.local/301",
                    "resolvido", "Arquivo Morto", "2026-12-01", "", null, null);

            // Arquivar via changeStatus: some da lista padrão, das contagens e da busca global
            SupportTicket archived = sa.updateTicket().changeStatus(done.id(), "arquivado", done.revision());
            assertEquals(SupportTicketStatus.ARQUIVADO, archived.status());
            assertTrue(archived.status().closed());
            assertEquals(SupportTicketStatus.ARQUIVADO, SupportTicketStatus.fromCode("arquivado"));

            List<SupportTicket> visible = sa.listTickets().list(null, null, null);
            assertEquals(List.of(active.id()), visible.stream().map(SupportTicket::id).toList());
            assertEquals(List.of(archived.id()),
                    sa.listTickets().list(null, SupportTicketStatus.ARQUIVADO, null).stream()
                            .map(SupportTicket::id).toList());
            assertEquals(0, sa.listTickets().list(null, SupportTicketStatus.RESOLVIDO, null).size());

            // Busca textual também não devolve arquivados; a busca global também não
            assertEquals(0, sa.listTickets().list("share", null, null).size());
            assertEquals(1, sa.listTickets().list("share", SupportTicketStatus.ARQUIVADO, null).size());
            assertTrue(sa.search().search("share").isEmpty());

            // Sistemas de chamados arquivados não poluem o filtro de sistema
            assertEquals(List.of("TI"), sa.listTickets().systems());

            // Restaurar devolve o chamado para a lista, com status Aberto
            SupportTicket restored = sa.updateTicket().changeStatus(archived.id(), "aberto", archived.revision());
            assertEquals(SupportTicketStatus.ABERTO, restored.status());
            assertEquals(2, sa.listTickets().list(null, null, null).size());
            assertEquals(List.of("Arquivo Morto", "TI"), sa.listTickets().systems());
            assertTrue(sa.search().search("share").stream()
                    .anyMatch(hit -> hit.kind().equals("ticket") && hit.id() == done.id()));

            // Ainda é possível excluir um arquivado
            sa.updateTicket().changeStatus(restored.id(), "arquivado", restored.revision());
            assertDoesNotThrow(() -> sa.deleteTicket().execute(restored.id()));
        }
    }

    @Test void schemaUpgradeFromV13RelaxesTheStatusCheck() throws Exception {
        String url = TestDb.freshUrl();
        // Banco na forma v13: CHECK sem 'arquivado' e versão gravada 13.
        try (Db db = Db.open(dir, url)) {
            assertEquals(Migrations.VERSION, db.migrationVersion());
            db.exec("ALTER TABLE support_ticket DROP CONSTRAINT support_ticket_status_check");
            db.exec("ALTER TABLE support_ticket ADD CONSTRAINT support_ticket_status_check "
                    + "CHECK (status IN ('aberto','em_andamento','aguardando','resolvido','fechado'))");
            db.exec("UPDATE schema_migrations SET version = 13");
            assertEquals(13, db.migrationVersion());
            assertThrows(Problema.class, () -> db.exec(
                    "INSERT INTO support_ticket(company_id, title, url, status, opened_at) "
                            + "VALUES(" + db.company() + ", 'x', 'https://a.local/1', 'arquivado', '2026-12-01')"));
        }
        try (Db db = Db.open(dir, url)) {
            assertEquals(Migrations.VERSION, db.migrationVersion());
            // A migração v13 -> v14 recriou o CHECK: 'arquivado' aceito, lixo ainda rejeitado.
            assertDoesNotThrow(() -> db.exec(
                    "INSERT INTO support_ticket(company_id, title, url, status, opened_at) "
                            + "VALUES(" + db.company() + ", 'Arquivado direto', 'https://a.local/2', 'arquivado', '2026-12-01')"));
            assertThrows(Problema.class, () -> db.exec(
                    "INSERT INTO support_ticket(company_id, title, url, status, opened_at) "
                            + "VALUES(" + db.company() + ", 'x', 'https://a.local/3', 'status_invalido', '2026-12-01')"));
            PontoApplication root = new PontoApplication(db);
            PontoApplication sa = root.forCompany(root.companyId());
            assertEquals(1, sa.listTickets().list(null, SupportTicketStatus.ARQUIVADO, null).size());
            assertEquals(0, sa.listTickets().list(null, null, null).size());
        }
    }

    @Test void linksToNotesAndKanbanCardsRespectCompanyAndSurviveTargetDeletion() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication root = new PontoApplication(db);
            int a = root.companyId();
            int b = root.createCompany().execute("Outra", "", "", "", "").id();
            PontoApplication sa = root.forCompany(a);
            PontoApplication sb = root.forCompany(b);

            Note noteA = sa.createNote().execute("Runbook VPN", "passos");
            KanbanColumn colA = sa.getKanbanBoard().columns().getFirst();
            KanbanCard cardA = sa.createKanbanCard().execute("Investigar VPN", "detalhes", colA.id());

            // Empresa B não pode vincular nota ou card da empresa A
            assertThrows(Bad.class, () -> sb.createTicket().execute(
                    "INC-2", "Cross", "https://example.com/2", "aberto", "TI", "", "", noteA.id(), null));
            assertThrows(Bad.class, () -> sb.createTicket().execute(
                    "INC-3", "Cross", "https://example.com/3", "aberto", "TI", "", "", null, cardA.id()));

            // Empresa A vincula ambos e recebe os títulos via JOIN
            SupportTicket linked = sa.createTicket().execute(
                    "INC-200", "Queda VPN", "https://suporte.local/200",
                    "aberto", "Redes", "2026-12-03", "", noteA.id(), cardA.id());
            assertEquals(noteA.id(), linked.noteId());
            assertEquals("Runbook VPN", linked.noteTitle());
            assertEquals(cardA.id(), linked.kanbanCardId());
            assertEquals("Investigar VPN", linked.kanbanCardTitle());

            // Renomear nota atualiza título refletido na listagem em cache
            sa.listTickets().list(null, null, null); // aquece o cache
            sa.updateNote().execute(noteA.id(), "Runbook VPN v2", "passos", noteA.revision());
            SupportTicket afterRename = sa.listTickets().list(null, null, null).getFirst();
            assertEquals("Runbook VPN v2", afterRename.noteTitle());

            // Apagar nota e card preserva o chamado com vínculos limpos (ON DELETE SET NULL)
            sa.deleteNote().execute(noteA.id());
            sa.deleteKanbanCard().execute(cardA.id());
            SupportTicket afterDelete = sa.listTickets().list(null, null, null).getFirst();
            assertNull(afterDelete.noteId());
            assertEquals("", afterDelete.noteTitle());
            assertNull(afterDelete.kanbanCardId());
            assertEquals("", afterDelete.kanbanCardTitle());
        }
    }

    @Test void companyWithTicketsCannotBeDeleted() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication root = new PontoApplication(db);
            int b = root.createCompany().execute("Temporaria", "", "", "", "").id();
            PontoApplication sb = root.forCompany(b);

            SupportTicket t = sb.createTicket().execute(
                    "INC-9", "Chamado ativo", "https://suporte.local/9",
                    "aberto", "TI", "2026-12-03", "", null, null);
            assertThrows(Bad.class, () -> root.deleteCompany().execute(b));

            sb.deleteTicket().execute(t.id());
            assertDoesNotThrow(() -> root.deleteCompany().execute(b));
        }
    }
}
