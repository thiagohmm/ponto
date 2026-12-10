package ponto.application.usecase;

import org.junit.jupiter.api.Test;
import ponto.application.port.in.documents.ListDocumentsQuery;
import ponto.application.port.in.kanban.GetKanbanBoardQuery;
import ponto.application.port.in.tickets.ListTicketsQuery;
import ponto.domain.model.DocFile;
import ponto.domain.model.DocTag;
import ponto.domain.model.KanbanCard;
import ponto.domain.model.KanbanColumn;
import ponto.domain.model.Note;
import ponto.domain.model.SearchHit;
import ponto.domain.model.SupportTicket;
import ponto.domain.model.SupportTicketStatus;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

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

    private static KanbanCard card(int id, int columnId, String title) {
        return new KanbanCard(id, columnId, title, "", "", 0, 1, "2026-01-05", "2026-01-06", List.of());
    }

    private static DocFile doc(int id) {
        return new DocFile(id, "Politica CRM.pdf", "doc/" + id + ".pdf", 1234, "application/pdf", "2026-01-07");
    }

    private static ListDocumentsQuery documents(List<DocFile> docs) {
        return new ListDocumentsQuery() {
            @Override public List<DocFile> list(String q, Integer tagId) { return docs; }
            @Override public DocFile byId(int id) { return null; }
            @Override public String state(int id) { return "ready"; }
            @Override public Map<Integer, String> statesFor(List<Integer> docIds) { return Map.of(); }
            @Override public Map<Integer, List<DocTag>> tagsFor(List<Integer> docIds) { return Map.of(); }
        };
    }

    private record Harness(GlobalSearchInteractor interactor, AtomicInteger columnLoads) { }

    private static Harness harness(List<Note> notes, List<SupportTicket> tickets, List<KanbanCard> cards, List<DocFile> docs) {
        List<KanbanColumn> columns = List.of(new KanbanColumn(7, "A fazer", 0, ""));
        AtomicInteger columnLoads = new AtomicInteger();
        return new Harness(new GlobalSearchInteractor(
                (q, mode) -> notes,
                new ListTicketsQuery() {
                    @Override public List<SupportTicket> list(String query, SupportTicketStatus status, String system) { return tickets; }
                    @Override public List<String> systems() { return List.of(); }
                    @Override public SupportTicket byId(int id) { return null; }
                },
                new GetKanbanBoardQuery() {
                    @Override public List<KanbanColumn> columns() { columnLoads.incrementAndGet(); return columns; }
                    @Override public List<KanbanCard> cards() { return cards; }
                    @Override public KanbanCard cardById(int id) { return null; }
                    @Override public List<String> activityOn(LocalDate dia) { return List.of(); }
                },
                documents(docs)), columnLoads);
    }

    @Test
    void aggregatesTheFourDomainsWithTheirClientRoutes() {
        Harness h = harness(List.of(note(1)), List.of(ticket(2)),
                List.of(card(3, 7, "Revisar contrato CRM")), List.of(doc(4)));
        List<SearchHit> hits = h.interactor().search("CRM");

        assertEquals(4, hits.size());
        assertEquals("note", hits.get(0).kind());
        assertEquals("/notas/1", hits.get(0).route());
        assertEquals("ticket", hits.get(1).kind());
        assertEquals("/chamados?ticket=2", hits.get(1).route());
        assertEquals("card", hits.get(2).kind());
        assertEquals("/kanban?card=3", hits.get(2).route());
        assertEquals("document", hits.get(3).kind());
        assertEquals("/documentos?doc=4", hits.get(3).route());
    }

    @Test
    void cardsOnlyMatchWhenEveryTermAppearsInTitleOrBody() {
        KanbanCard crm = card(3, 7, "Revisar contrato CRM");
        KanbanCard unrelated = card(4, 7, "Revisar contrato");

        // "CRM" matches the title of the first card only.
        assertEquals(List.of(3), hitsOfKind("CRM", List.of(crm, unrelated), "card"));

        // The body also counts: "contrato kafka" spans title + body.
        KanbanCard kafkaInBody = new KanbanCard(5, 7, "Revisar contrato", "topico kafka do consumidor",
                "", 0, 1, "2026-01-05", "2026-01-06", List.of());
        assertEquals(List.of(5), hitsOfKind("contrato kafka", List.of(kafkaInBody), "card"));

        // A term missing everywhere refuses the card — the body has no "crash".
        assertEquals(List.of(), hitsOfKind("crash", List.of(kafkaInBody), "card"));
    }

    @Test
    void cardMatchingIsCaseAndAccentInsensitive() {
        KanbanCard kafka = card(3, 7, "Consumidor Ação");
        assertEquals(List.of(3), hitsOfKind("acao", List.of(kafka), "card"));
        assertEquals(List.of(3), hitsOfKind("AÇÃO", List.of(kafka), "card"));
    }

    @Test
    void kanbanColumnsAreLoadedOncePerSearch() {
        Harness h = harness(List.of(), List.of(), List.of(card(3, 7, "CRM"), card(4, 7, "CRM 2")), List.of());
        h.interactor().search("CRM");
        assertEquals(1, h.columnLoads().get(), "columns() is consulted a single time per search");
    }

    @Test
    void ticketFallsBackToItsCodeThenItsIdAndCarriesStatusAndSystem() {
        Harness h = harness(List.of(), List.of(ticket(2)), List.of(), List.of());
        SearchHit hit = h.interactor().search("CRM").get(0);
        assertEquals("Fila travada", hit.title());
        assertEquals("Aberto · CRM", hit.subtitle());
    }

    @Test
    void cardSubtitleIsTheColumnName() {
        Harness h = harness(List.of(), List.of(), List.of(card(3, 7, "CRM")), List.of());
        assertEquals("A fazer", h.interactor().search("CRM").get(0).subtitle());
    }

    @Test
    void documentCarriesNameAndKindAsSubtitle() {
        Harness h = harness(List.of(), List.of(), List.of(), List.of(doc(4)));
        SearchHit hit = h.interactor().search("CRM").get(0);
        assertEquals("Politica CRM.pdf", hit.title());
        assertEquals("PDF", hit.subtitle());
    }

    @Test
    void noteExcerptStripsMarkdownAndTruncates() {
        Harness h = harness(List.of(note(1)), List.of(), List.of(), List.of());
        assertFalse(h.interactor().search("CRM").get(0).subtitle().contains("*"), "markdown bold is stripped");
        assertFalse(h.interactor().search("CRM").get(0).subtitle().contains("`"), "markdown code is stripped");

        String longBody = "a".repeat(300);
        Note big = new Note(9, "T", longBody, "", "", null, List.of(), 1);
        Harness bigH = harness(List.of(big), List.of(), List.of(), List.of());
        String excerpt = bigH.interactor().search("x").get(0).subtitle();
        assertTrue(excerpt.length() <= 101, "excerpt is capped near 100 chars");
        assertTrue(excerpt.endsWith("…"), "truncation is marked");
    }

    @Test
    void blankQueryShortCircuitsWithoutTouchingTheDomains() {
        Harness h = harness(List.of(note(1)), List.of(ticket(2)), List.of(card(3, 7, "x")), List.of(doc(4)));
        assertTrue(h.interactor().search("  ").isEmpty());
        assertTrue(h.interactor().search(null).isEmpty());
        assertEquals(0, h.columnLoads().get(), "no column load on a blank query");
    }

    private static List<Integer> hitsOfKind(String query, List<KanbanCard> cards, String kind) {
        Harness h = harness(List.of(), List.of(), cards, List.of());
        return h.interactor().search(query).stream()
                .filter(hit -> hit.kind().equals(kind))
                .map(SearchHit::id)
                .toList();
    }
}
