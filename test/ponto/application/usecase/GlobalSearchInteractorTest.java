package ponto.application.usecase;

import org.junit.jupiter.api.Test;
import ponto.application.port.in.kanban.GetKanbanBoardQuery;
import ponto.application.port.in.tickets.ListTicketsQuery;
import ponto.domain.model.KanbanCard;
import ponto.domain.model.KanbanColumn;
import ponto.domain.model.Note;
import ponto.domain.model.SearchHit;
import ponto.domain.model.SupportTicket;
import ponto.domain.model.SupportTicketStatus;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The unified `/api/search` aggregation: which domains, which route, which fallbacks. */
class GlobalSearchInteractorTest {
    private static Note note(int id) {
        return new Note(id, "Prova CRM 2026", "reprovedor **noturno** e `gatilho`", "2026-01-01", "2026-01-02", null, List.of(), 1);
    }

    private static SupportTicket ticket(int id) {
        return new SupportTicket(id, "CRM-118", "Fila travada", "https://x", SupportTicketStatus.ABERTO,
                "CRM", LocalDate.parse("2026-01-03"), "", null, null, null, null, 1, "2026-01-03", "2026-01-04");
    }

    private static KanbanCard card(int id, int columnId) {
        return new KanbanCard(id, columnId, "Revisar contrato", "", "", 0, 1, "2026-01-05", "2026-01-06", List.of());
    }

    private static GlobalSearchInteractor interactor(List<Note> notes, List<SupportTicket> tickets, List<KanbanCard> cards) {
        List<KanbanColumn> columns = List.of(new KanbanColumn(7, "A fazer", 0, ""));
        return new GlobalSearchInteractor(
                (q, mode) -> notes,
                new ListTicketsQuery() {
                    @Override public List<SupportTicket> list(String query, SupportTicketStatus status, String system) { return tickets; }
                    @Override public List<String> systems() { return List.of(); }
                    @Override public SupportTicket byId(int id) { return null; }
                },
                new GetKanbanBoardQuery() {
                    @Override public List<KanbanColumn> columns() { return columns; }
                    @Override public List<KanbanCard> cards() { return cards; }
                    @Override public KanbanCard cardById(int id) { return null; }
                    @Override public List<String> activityOn(LocalDate dia) { return List.of(); }
                });
    }

    @Test
    void aggregatesTheThreeDomainsWithTheirClientRoutes() {
        List<SearchHit> hits = interactor(List.of(note(1)), List.of(ticket(2)), List.of(card(3, 7))).search("CRM");

        assertEquals(3, hits.size());
        assertEquals("note", hits.get(0).kind());
        assertEquals("/notas/1", hits.get(0).route());
        assertEquals("ticket", hits.get(1).kind());
        assertEquals("/chamados?ticket=2", hits.get(1).route());
        assertEquals("card", hits.get(2).kind());
        assertEquals("/kanban?card=3", hits.get(2).route());
    }

    @Test
    void ticketFallsBackToItsCodeThenItsIdAndCarriesStatusAndSystem() {
        List<SearchHit> hits = interactor(List.of(), List.of(ticket(2)), List.of()).search("CRM");
        SearchHit hit = hits.get(0);
        assertEquals("Fila travada", hit.title());
        assertEquals("Aberto · CRM", hit.subtitle());
    }

    @Test
    void cardSubtitleIsTheColumnName() {
        List<SearchHit> hits = interactor(List.of(), List.of(), List.of(card(3, 7))).search("CRM");
        assertEquals("A fazer", hits.get(0).subtitle());
    }

    @Test
    void noteExcerptStripsMarkdownAndTruncates() {
        List<SearchHit> hits = interactor(List.of(note(1)), List.of(), List.of()).search("CRM");
        assertFalse(hits.get(0).subtitle().contains("*"), "markdown bold is stripped");
        assertFalse(hits.get(0).subtitle().contains("`"), "markdown code is stripped");

        String longBody = "a".repeat(300);
        Note big = new Note(9, "T", longBody, "", "", null, List.of(), 1);
        String excerpt = interactor(List.of(big), List.of(), List.of()).search("x").get(0).subtitle();
        assertTrue(excerpt.length() <= 101, "excerpt is capped near 100 chars");
        assertTrue(excerpt.endsWith("…"), "truncation is marked");
    }

    @Test
    void blankQueryShortCircuitsWithoutTouchingTheDomains() {
        assertTrue(interactor(List.of(note(1)), List.of(ticket(2)), List.of(card(3, 7))).search("  ").isEmpty());
        assertTrue(interactor(List.of(note(1)), List.of(), List.of()).search(null).isEmpty());
    }
}
