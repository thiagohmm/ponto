package ponto.application.usecase.alerts;

import org.junit.jupiter.api.Test;
import ponto.application.port.in.files.GetStorageStatusQuery;
import ponto.application.port.in.kanban.GetKanbanBoardQuery;
import ponto.application.port.in.tickets.ListTicketsQuery;
import ponto.application.port.in.timesheet.GetHomeQuery;
import ponto.application.port.out.AlertSettingsRepository;
import ponto.application.port.out.AttachmentRepository;
import ponto.domain.model.alerts.Alert;
import ponto.domain.model.alerts.AlertKind;
import ponto.domain.model.alerts.AlertSettings;
import ponto.domain.model.alerts.AlertsView;
import ponto.domain.model.alerts.SyncFailure;
import ponto.domain.model.common.Time;
import ponto.domain.model.kanban.KanbanBlock;
import ponto.domain.model.kanban.KanbanCard;
import ponto.domain.model.kanban.KanbanColumn;
import ponto.domain.model.kanban.KanbanCardFile;
import ponto.domain.model.notes.NoteFile;
import ponto.domain.model.tickets.SupportTicket;
import ponto.domain.model.tickets.SupportTicketStatus;
import ponto.domain.model.timesheet.HomeView;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The alerts composition, driven by in-memory fakes — no DB, no HTTP. */
class ListAlertsInteractorTest {
    private static final LocalDate TODAY = LocalDate.now();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    @Test void composesAlertsFromEverySourceOrderedBySeverity() {
        var tickets = new FakeTickets(List.of(
                ticket(2, SupportTicketStatus.ABERTO, TODAY.minusDays(10)),   // old -> alert
                ticket(3, SupportTicketStatus.ABERTO, TODAY.minusDays(1)),    // fresh -> none
                ticket(4, SupportTicketStatus.RESOLVIDO, TODAY.minusDays(90)))); // closed -> none

        var kanban = new FakeKanban(
                List.of(new KanbanColumn(1, "A fazer", 0, ""),
                        new KanbanColumn(2, "Em andamento", 1, ""),
                        new KanbanColumn(3, "Feito", 2, "")),
                List.of(
                        card(1, 1, TODAY.minusDays(1).toString(), nowStamp(), List.of()),            // overdue
                        card(2, 2, "", nowLdt().minusDays(20).format(STAMP), List.of()),               // stuck
                        card(3, 3, TODAY.minusDays(5).toString(), nowStamp(), List.of()),             // done column -> none
                        card(4, 2, "", nowLdt().minusDays(20).format(STAMP),                          // blocked -> not stuck
                                List.of(new KanbanBlock(11, 4, "dep", "Dependência", "waiting",
                                        nowLdt().minusDays(20).format(STAMP), null)))));             // block open 20d

        var attachments = new FakeAttachments(List.of(
                new SyncFailure("note", 5, 42, "plano.pdf", "failed", "boom", nowStamp()),
                new SyncFailure("doc", 9, 9, "nf.pdf", "failed", "x", nowLdt().minusDays(4).format(STAMP))));

        var interactor = new ListAlertsInteractor(tickets, kanban, () -> home(true),
                new FakeStorage(true, true, 0), attachments, new FakeSettings(), () -> 1, () -> TODAY);
        AlertsView view = interactor.execute();

        List<String> keys = view.alerts().stream().map(Alert::key).toList();
        // alta: sync-failed (when mais recente) > card-overdue > balance-negative (when vazio);
        // media: doc-pending > ticket-old > block-open; baixa: card-stuck.
        assertEquals(List.of("sync-failed:note:5", "card-overdue:1", "balance-negative",
                "doc-pending:9", "ticket-old:2", "block-open:11", "card-stuck:2"), keys);

        Alert overdue = byKey(view, "card-overdue:1");
        assertEquals(AlertKind.CARD_OVERDUE, overdue.kind());
        assertEquals("alta", overdue.kind().severity());
        assertEquals("/kanban?card=1", overdue.route());
        assertTrue(overdue.detail().contains("Venceu em"));

        Alert stuck = byKey(view, "card-stuck:2");
        assertEquals("/kanban?card=2", stuck.route());
        assertTrue(stuck.detail().startsWith("Sem atualização há 20 dias"));

        Alert old = byKey(view, "ticket-old:2");
        assertEquals("/chamados?ticket=2", old.route());
        assertEquals(TODAY.minusDays(10).toString(), old.when());
        assertTrue(old.detail().contains("Aberto há 10 dias (status aberto)"));

        Alert block = byKey(view, "block-open:11");
        assertEquals("Dependência: waiting", block.detail());

        Alert failed = byKey(view, "sync-failed:note:5");
        assertEquals("/notas/42", failed.route());
        assertEquals("Falha: boom", failed.detail());

        Alert doc = byKey(view, "doc-pending:9");
        assertEquals("/documentos?doc=9", doc.route());
        assertEquals("media", doc.kind().severity());

        assertEquals(AlertSettings.defaults(), view.settings());
    }

    @Test void capsAt100Alerts() {
        List<KanbanCard> cards = new ArrayList<>();
        for (int i = 1; i <= 120; i++) cards.add(card(i, 1, TODAY.minusDays(1).toString(), nowStamp(), List.of()));
        var kanban = new FakeKanban(List.of(new KanbanColumn(1, "A fazer", 0, "")), cards);
        var interactor = new ListAlertsInteractor(new FakeTickets(List.of()), kanban, () -> home(false),
                new FakeStorage(true, true, 0), new FakeAttachments(List.of()), new FakeSettings(), () -> 1, () -> TODAY);
        AlertsView view = interactor.execute();
        assertEquals(ListAlertsInteractor.CAP, view.alerts().size());
        assertTrue(view.alerts().stream().allMatch(a -> a.kind() == AlertKind.CARD_OVERDUE));
    }

    @Test void storageDownAlertsOnlyWhenConfiguredAndDown() {
        var tickets = new FakeTickets(List.of());
        var kanban = new FakeKanban(List.of(), List.of());
        // Configured but down: the alert appears, with the queue size.
        var down = new ListAlertsInteractor(tickets, kanban, () -> home(false),
                new FakeStorage(true, false, 3), new FakeAttachments(List.of()), new FakeSettings(), () -> 1, () -> TODAY)
                .execute();
        Alert storage = byKey(down, "storage-down");
        assertEquals(AlertKind.SYNC_FAILED, storage.kind());
        assertEquals("3 objeto(s) na fila", storage.detail());
        assertEquals("/documentos", storage.route());
        // Not configured (no object store at all): nothing to complain about.
        var unconfigured = new ListAlertsInteractor(tickets, kanban, () -> home(false),
                new FakeStorage(false, false, 3), new FakeAttachments(List.of()), new FakeSettings(), () -> 1, () -> TODAY)
                .execute();
        assertTrue(unconfigured.alerts().isEmpty());
        // Configured and up: healthy.
        var up = new ListAlertsInteractor(tickets, kanban, () -> home(false),
                new FakeStorage(true, true, 0), new FakeAttachments(List.of()), new FakeSettings(), () -> 1, () -> TODAY)
                .execute();
        assertTrue(up.alerts().isEmpty());
    }

    @Test void docPendingVersusSyncFailedAndStuckUploads() {
        LocalDateTime now = LocalDateTime.now(Time.clock());
        String fresh = now.format(STAMP);
        String old = now.minusMinutes(30).format(STAMP);
        var attachments = new FakeAttachments(List.of(
                new SyncFailure("note", 1, 42, "a.pdf", "failed", "boom", fresh),
                new SyncFailure("note", 2, 42, "b.pdf", "uploading", "", fresh),           // in flight: transient
                new SyncFailure("note", 3, 42, "c.pdf", "uploading", "", old),             // stuck upload
                new SyncFailure("card", 4, 7, "d.pdf", "failed", "x", fresh),
                new SyncFailure("doc", 5, 5, "e.pdf", "failed", "y", fresh),
                new SyncFailure("doc", 6, 6, "f.pdf", "uploading", "", old)));
        var interactor = new ListAlertsInteractor(new FakeTickets(List.of()),
                new FakeKanban(List.of(), List.of()), () -> home(false),
                new FakeStorage(true, true, 0), attachments, new FakeSettings(), () -> 1, () -> TODAY);
        AlertsView view = interactor.execute();

        assertEquals("Falha: boom", byKey(view, "sync-failed:note:1").detail());
        assertEquals("/notas/42", byKey(view, "sync-failed:note:1").route());
        assertNull(view.alerts().stream().filter(a -> a.key().equals("sync-failed:note:2")).findFirst().orElse(null));
        assertEquals("Envio travado — tente novamente", byKey(view, "sync-failed:note:3").detail());
        assertEquals("/kanban?card=7", byKey(view, "sync-failed:card:4").route());
        assertEquals("Falha: y", byKey(view, "doc-pending:5").detail());
        assertEquals("/documentos?doc=5", byKey(view, "doc-pending:5").route());
        assertEquals("Aguardando envio", byKey(view, "doc-pending:6").detail());
        // Long errors are truncated, not spilled into the bell.
        var longErr = new ListAlertsInteractor(new FakeTickets(List.of()),
                new FakeKanban(List.of(), List.of()), () -> home(false),
                new FakeStorage(true, true, 0),
                new FakeAttachments(List.of(new SyncFailure("note", 8, 1, "g.pdf", "failed", "z".repeat(300), fresh))),
                new FakeSettings(), () -> 1, () -> TODAY).execute();
        assertTrue(byKey(longErr, "sync-failed:note:8").detail().endsWith("…"));
        assertTrue(byKey(longErr, "sync-failed:note:8").detail().length() < 140);
    }

    @Test void settingsArePassedThroughAndUsedByTheRules() {
        // ticketDays = 1: a ticket opened yesterday is already old.
        var tickets = new FakeTickets(List.of(ticket(1, SupportTicketStatus.ABERTO, TODAY.minusDays(1))));
        var settings = new FakeSettings();
        settings.current = AlertSettings.of(1, 14, 3);
        var interactor = new ListAlertsInteractor(tickets, new FakeKanban(List.of(), List.of()),
                () -> home(false), new FakeStorage(true, true, 0), new FakeAttachments(List.of()),
                settings, () -> 1, () -> TODAY);
        assertEquals(AlertSettings.of(1, 14, 3), interactor.execute().settings());
        assertEquals(1, interactor.execute().alerts().size());
    }

    // --- fakes ---

    private static Alert byKey(AlertsView v, String key) {
        return v.alerts().stream().filter(a -> a.key().equals(key)).findFirst()
                .orElseThrow(() -> new AssertionError("alerta ausente: " + key));
    }

    private static LocalDateTime nowLdt() { return LocalDateTime.now(Time.clock()); }

    private static String nowStamp() { return nowLdt().format(STAMP); }

    private static SupportTicket ticket(int id, SupportTicketStatus status, LocalDate openedAt) {
        return new SupportTicket(id, "T-" + id, "Ticket " + id, "https://x/" + id, status, "GLPI",
                openedAt, "", null, "", null, "", 1, "2026-01-01 00:00:00.000", "2026-01-01 00:00:00.000");
    }

    private static KanbanCard card(int id, int columnId, String due, String upd, List<KanbanBlock> blocks) {
        return new KanbanCard(id, columnId, "Card " + id, "", "", due, "", 0, 1,
                "2026-01-01 00:00:00.000", upd, blocks);
    }

    private static HomeView home(boolean bankNeg) {
        return new HomeView("alice", "Empresa A", 1, 0, 0, "dezembro", "0h", "0h", 0,
                "Horista", bankNeg, 0, "", "0", "0", "0", "0", "0",
                "continuous", "contínuo", "", "", "");
    }

    private record FakeTickets(List<SupportTicket> all) implements ListTicketsQuery {
        public List<SupportTicket> list(String query, SupportTicketStatus status, String system) { return all; }
        public List<String> systems() { return List.of(); }
        public SupportTicket byId(int id) { return null; }
    }

    private record FakeKanban(List<KanbanColumn> cols, List<KanbanCard> cards) implements GetKanbanBoardQuery {
        public List<KanbanColumn> columns() { return cols; }
        public List<KanbanCard> cards() { return cards; }
        public KanbanCard cardById(int id) { return null; }
        public List<String> activityOn(LocalDate dia) { return List.of(); }
    }

    private record FakeStorage(boolean configured, boolean up, int queue) implements GetStorageStatusQuery {
        public boolean configured() { return configured; }
        public boolean storageUp() { return up; }
        public int pending() { return queue; }
        public long maxUploadBytes() { return 0; }
        public long maxDocumentBytes() { return 0; }
    }

    private static final class FakeSettings implements AlertSettingsRepository {
        AlertSettings current = AlertSettings.defaults();
        public AlertSettings load(int companyId) { return current; }
        public void save(int companyId, AlertSettings settings) { current = settings; }
    }

    private record FakeAttachments(List<SyncFailure> failures) implements AttachmentRepository {
        public void start() { }
        public void close() { }
        public void retry() { }
        public boolean configured() { return true; }
        public boolean storageUp() { return true; }
        public int pending() { return 0; }
        public long maxUploadBytes() { return 0; }
        public long maxDocUploadBytes() { return 0; }
        public List<SyncFailure> syncFailures(int companyId) { return failures; }
        public Map<Integer, List<String>> namesByNotes(int companyId, Collection<Integer> noteIds) { return Map.of(); }
        public List<NoteFile> listNoteFiles(int companyId, int noteId) { return List.of(); }
        public Map<Integer, String> statesForNote(int companyId, int noteId) { return Map.of(); }
        public NoteFile addNoteFile(int companyId, int noteId, String name, String contentType, byte[] data) { throw unused(); }
        public NoteFile mustNoteFile(int companyId, int id) { throw unused(); }
        public byte[] downloadNoteFile(int companyId, int id) { throw unused(); }
        public void removeNoteFile(int companyId, int id) { throw unused(); }
        public String noteFileState(int companyId, int id) { throw unused(); }
        public List<KanbanCardFile> listCardFiles(int companyId, int cardId) { return List.of(); }
        public Map<Integer, String> statesForCard(int companyId, int cardId) { return Map.of(); }
        public KanbanCardFile addCardFile(int companyId, int cardId, String name, String contentType, byte[] data) { throw unused(); }
        public KanbanCardFile mustCardFile(int companyId, int id) { throw unused(); }
        public byte[] downloadCardFile(int companyId, int id) { throw unused(); }
        public void removeCardFile(int companyId, int id) { throw unused(); }
        public String cardFileState(int companyId, int id) { throw unused(); }
        public void scheduleNoteDeletion(int companyId, int noteId) { throw unused(); }
        public void scheduleCardDeletion(int companyId, int cardId) { throw unused(); }
        public void kick() { }
        private static UnsupportedOperationException unused() {
            return new UnsupportedOperationException("not needed by the alerts interactor");
        }
    }
}