package ponto.domain.model;

import org.junit.jupiter.api.Test;
import ponto.domain.exception.Bad;
import ponto.domain.model.alerts.AlertKind;
import ponto.domain.model.alerts.AlertRules;
import ponto.domain.model.alerts.AlertSettings;
import ponto.domain.model.alerts.SyncFailure;
import ponto.domain.model.kanban.KanbanBlock;
import ponto.domain.model.kanban.KanbanCard;
import ponto.domain.model.tickets.SupportTicket;
import ponto.domain.model.tickets.SupportTicketStatus;
import ponto.domain.model.timesheet.HomeView;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Pure alert rules and settings — no DB, no framework, no clock. */
class AlertsTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 19);

    @Test void settingsValidateTheDayRange() {
        assertEquals(new AlertSettings(7, 14, 3), AlertSettings.defaults());
        assertEquals(new AlertSettings(1, 1, 1), AlertSettings.of(1, 1, 1));
        assertEquals(new AlertSettings(365, 365, 365), AlertSettings.of(365, 365, 365));
        assertThrows(Bad.class, () -> AlertSettings.of(0, 14, 3));
        assertThrows(Bad.class, () -> AlertSettings.of(7, 0, 3));
        assertThrows(Bad.class, () -> AlertSettings.of(7, 14, 0));
        assertThrows(Bad.class, () -> AlertSettings.of(-1, 14, 3));
        assertThrows(Bad.class, () -> AlertSettings.of(366, 14, 3));
        assertThrows(Bad.class, () -> AlertSettings.of(7, 366, 3));
        assertThrows(Bad.class, () -> AlertSettings.of(7, 14, 366));
    }

    @Test void kindOfResolvesCodesAndRefusesUnknown() {
        assertEquals(AlertKind.TICKET_OLD, AlertKind.of("ticket-old"));
        assertEquals(AlertKind.CARD_OVERDUE, AlertKind.of(" card-overdue "));
        assertEquals(AlertKind.SYNC_FAILED, AlertKind.of("SYNC-FAILED"));
        assertEquals("card-stuck", AlertKind.CARD_STUCK.code());
        assertEquals("Tarefa parada", AlertKind.CARD_STUCK.label());
        assertEquals("baixa", AlertKind.CARD_STUCK.severity());
        assertThrows(Bad.class, () -> AlertKind.of("nope"));
        assertThrows(Bad.class, () -> AlertKind.of(null));
        // Severity ordering: alta (0) before media (1) before baixa (2).
        assertEquals(0, AlertKind.CARD_OVERDUE.severityRank());
        assertEquals(0, AlertKind.BALANCE_NEGATIVE.severityRank());
        assertEquals(0, AlertKind.SYNC_FAILED.severityRank());
        assertEquals(1, AlertKind.TICKET_OLD.severityRank());
        assertEquals(1, AlertKind.BLOCK_OPEN.severityRank());
        assertEquals(1, AlertKind.DOC_PENDING.severityRank());
        assertEquals(2, AlertKind.CARD_STUCK.severityRank());
    }

    @Test void ticketOldFiresAtTheThresholdAndNeverOnClosedStatuses() {
        SupportTicket open = ticket(1, SupportTicketStatus.ABERTO, TODAY.minusDays(7));
        assertTrue(AlertRules.ticketOld(open, TODAY, 7));   // exactly at the threshold
        assertFalse(AlertRules.ticketOld(open, TODAY, 8));  // one day short
        assertTrue(AlertRules.ticketOld(ticket(2, SupportTicketStatus.EM_ANDAMENTO, TODAY.minusDays(30)), TODAY, 7));
        assertTrue(AlertRules.ticketOld(ticket(3, SupportTicketStatus.AGUARDANDO, TODAY.minusDays(7)), TODAY, 7));
        // Resolved/closed/archived never alert, no matter how old.
        assertFalse(AlertRules.ticketOld(ticket(4, SupportTicketStatus.RESOLVIDO, TODAY.minusDays(90)), TODAY, 7));
        assertFalse(AlertRules.ticketOld(ticket(5, SupportTicketStatus.FECHADO, TODAY.minusDays(90)), TODAY, 7));
        assertFalse(AlertRules.ticketOld(ticket(6, SupportTicketStatus.ARQUIVADO, TODAY.minusDays(90)), TODAY, 7));
        assertFalse(AlertRules.ticketOld(null, TODAY, 7));
    }

    @Test void cardOverdueIgnoresDoneColumnAndEmptyDue() {
        assertTrue(AlertRules.cardOverdue(card(1, "2026-12-18"), false, TODAY));
        assertFalse(AlertRules.cardOverdue(card(2, "2026-12-19"), false, TODAY)); // due today is not overdue
        assertFalse(AlertRules.cardOverdue(card(3, "2026-12-20"), false, TODAY));
        assertFalse(AlertRules.cardOverdue(card(4, ""), false, TODAY));           // empty due
        assertFalse(AlertRules.cardOverdue(card(5, "2026-12-18"), true, TODAY));  // done column
        assertFalse(AlertRules.cardOverdue(card(6, "garbage"), false, TODAY));    // unparseable
        assertFalse(AlertRules.cardOverdue(null, false, TODAY));
    }

    @Test void cardStuckIgnoresBlockedCardsAndDoneColumns() {
        KanbanCard stuck = card(1, "", "2026-12-01 09:00:00.000");
        assertTrue(AlertRules.cardStuck(stuck, false, TODAY, 14)); // upd <= today-14
        assertFalse(AlertRules.cardStuck(card(2, "", "2026-12-06 09:00:00.000"), false, TODAY, 14)); // one day short
        KanbanCard blocked = new KanbanCard(3, 1, "t", "", "", "", 0, 1,
                "2026-01-01 00:00:00.000", "2026-12-01 09:00:00.000",
                List.of(new KanbanBlock(1, 3, "dep", "Dependência", "waiting", "2026-12-01 00:00:00.000", null)));
        assertTrue(blocked.blocked());
        assertFalse(AlertRules.cardStuck(blocked, false, TODAY, 14)); // blocked -> not stuck
        assertFalse(AlertRules.cardStuck(stuck, true, TODAY, 14));    // done column
        assertFalse(AlertRules.cardStuck(card(4, "", null), false, TODAY, 14)); // no upd stamp
    }

    @Test void blockOpenFiresOnlyForEpisodesOpenLongEnough() {
        KanbanBlock open = new KanbanBlock(1, 10, "dep", "Dependência", "waiting", "2026-12-15 00:00:00.000", null);
        assertTrue(AlertRules.blockOpen(open, TODAY, 3));  // 4 days open >= 3
        assertFalse(AlertRules.blockOpen(open, TODAY, 5)); // 4 days < 5
        KanbanBlock cleared = new KanbanBlock(2, 10, "dep", "Dependência", "waiting",
                "2026-12-01 00:00:00.000", "2026-12-02 00:00:00.000");
        assertFalse(cleared.open());
        assertFalse(AlertRules.blockOpen(cleared, TODAY, 3));
        assertFalse(AlertRules.blockOpen(null, TODAY, 3));
    }

    @Test void balanceNegativeReadsTheHomeFlag() {
        assertTrue(AlertRules.balanceNegative(home(true)));
        assertFalse(AlertRules.balanceNegative(home(false)));
        assertFalse(AlertRules.balanceNegative(null));
    }

    @Test void doneColumnMatchingMirrorsTheKanbanStore() {
        assertTrue(AlertRules.isDoneColumn("Feito"));
        assertTrue(AlertRules.isDoneColumn("feito"));
        assertTrue(AlertRules.isDoneColumn("  FEITO  "));
        assertFalse(AlertRules.isDoneColumn("A fazer"));
        assertFalse(AlertRules.isDoneColumn("Feito demais"));
        assertFalse(AlertRules.isDoneColumn(null));
    }

    @Test void syncFailureCarriesKindStateAndParent() {
        SyncFailure note = new SyncFailure("note", 5, 42, "a.pdf", "failed", "boom", "2026-12-19 10:00:00.000");
        assertEquals("note", note.kind());
        assertEquals(42, note.parentId());
        SyncFailure doc = new SyncFailure("doc", 9, 9, "b.pdf", "uploading", "", "");
        assertEquals(9, doc.parentId());
        assertEquals("uploading", doc.state());
    }

    private static SupportTicket ticket(int id, SupportTicketStatus status, LocalDate openedAt) {
        return new SupportTicket(id, "T-" + id, "Ticket " + id, "https://x/" + id, status, "GLPI",
                openedAt, "", null, "", null, "", 1, "2026-01-01 00:00:00.000", "2026-01-01 00:00:00.000");
    }

    private static KanbanCard card(int id, String due) { return card(id, due, "2026-12-19 08:00:00.000"); }

    private static KanbanCard card(int id, String due, String upd) {
        return new KanbanCard(id, 1, "Card " + id, "", "", due, 0, 1, "2026-01-01 00:00:00.000", upd, List.of());
    }

    private static HomeView home(boolean bankNeg) {
        return new HomeView("alice", "Empresa A", 1, 0, 0, "dezembro", "0h", "0h", 0,
                "Horista", bankNeg, 0, "", "0", "0", "0", "0", "0");
    }
}