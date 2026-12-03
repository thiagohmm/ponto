package ponto.domain.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.TestDb;
import ponto.adapter.out.persistence.Db;
import ponto.bootstrap.PontoApplication;
import ponto.domain.exception.Bad;
import ponto.domain.exception.Conflict;
import ponto.domain.exception.NotFound;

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
            int b = root.createCompany().execute("Outra", "", "").id();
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

    @Test void linksToNotesAndKanbanCardsRespectCompanyAndSurviveTargetDeletion() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication root = new PontoApplication(db);
            int a = root.companyId();
            int b = root.createCompany().execute("Outra", "", "").id();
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
            int b = root.createCompany().execute("Temporaria", "", "").id();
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
