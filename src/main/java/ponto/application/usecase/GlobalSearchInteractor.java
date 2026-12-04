package ponto.application.usecase;

import ponto.application.port.in.SearchProvider;
import ponto.application.port.in.kanban.GetKanbanBoardQuery;
import ponto.application.port.in.notes.SearchNotesQuery;
import ponto.application.port.in.tickets.ListTicketsQuery;
import ponto.domain.model.KanbanCard;
import ponto.domain.model.KanbanColumn;
import ponto.domain.model.Note;
import ponto.domain.model.SearchHit;
import ponto.domain.model.SupportTicket;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

/**
 * Orchestrates the per-domain queries (notes, support tickets, kanban cards) and
 * flattens them into unified {@link SearchHit}s for the global overlay. Each hit
 * carries the client route the SPA should navigate to on selection.
 */
public final class GlobalSearchInteractor implements SearchProvider {
    private final SearchNotesQuery notes;
    private final ListTicketsQuery tickets;
    private final GetKanbanBoardQuery kanban;

    public GlobalSearchInteractor(SearchNotesQuery notes, ListTicketsQuery tickets, GetKanbanBoardQuery kanban) {
        this.notes = notes;
        this.tickets = tickets;
        this.kanban = kanban;
    }

    @Override
    public List<SearchHit> search(String query) {
        String needle = query == null ? "" : query.trim();
        if (needle.isEmpty()) return List.of();

        List<SearchHit> hits = new ArrayList<>();
        for (Note n : notes.execute(needle, "text"))
            hits.add(new SearchHit("note", n.id(), blankOr(n.title(), "(sem título)"), excerpt(n.body()), "/notas/" + n.id()));
        for (SupportTicket t : tickets.list(needle, null, null))
            hits.add(new SearchHit("ticket", t.id(), blankOr(blankOr(t.title(), t.code()), "#" + t.id()),
                    statusLine(t), "/chamados?ticket=" + t.id()));
        for (KanbanCard c : kanban.cards())
            hits.add(new SearchHit("card", c.id(), blankOr(c.title(), "(sem título)"),
                    columnOf(c), "/kanban?card=" + c.id()));
        return hits;
    }

    private static String statusLine(SupportTicket t) {
        StringJoiner j = new StringJoiner(" · ");
        j.add(t.status().label());
        if (t.system() != null && !t.system().isBlank()) j.add(t.system());
        return j.toString();
    }

    private String columnOf(KanbanCard c) {
        return kanban.columns().stream()
                .filter(col -> col.id() == c.columnId())
                .map(KanbanColumn::name)
                .findFirst()
                .orElse("");
    }

    /** First ~100 non-blank characters of the body, markdown stripped, for context. */
    private static String excerpt(String body) {
        if (body == null) return "";
        String text = body.replaceAll("\\*{1,3}", "").replaceAll("`+", "").trim();
        int end = Math.min(text.length(), 100);
        String out = text.substring(0, end).stripTrailing();
        return text.length() > end ? out + "…" : out;
    }

    private static String blankOr(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
