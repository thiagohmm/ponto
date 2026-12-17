package ponto.application.usecase;

import ponto.application.port.in.SearchProvider;
import ponto.application.port.in.documents.ListDocumentsQuery;
import ponto.application.port.in.kanban.GetKanbanBoardQuery;
import ponto.application.port.in.notes.SearchNotesQuery;
import ponto.application.port.in.tickets.ListTicketsQuery;
import ponto.application.port.in.timesheet.ListEntriesQuery;
import ponto.domain.model.documents.DocFile;
import ponto.domain.model.timesheet.Entry;
import ponto.domain.model.kanban.KanbanCard;
import ponto.domain.model.kanban.KanbanColumn;
import ponto.domain.model.notes.Note;
import ponto.domain.model.search.SearchHit;
import ponto.domain.model.common.Str;
import ponto.domain.model.tickets.SupportTicket;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * Orchestrates the per-domain queries (notes, support tickets, kanban cards,
 * documents, timesheet entries) and flattens them into unified {@link SearchHit}s
 * for the global overlay. Each hit carries the client route the SPA should
 * navigate to on selection.
 */
public final class GlobalSearchInteractor implements SearchProvider {
    private final SearchNotesQuery notes;
    private final ListTicketsQuery tickets;
    private final GetKanbanBoardQuery kanban;
    private final ListDocumentsQuery documents;
    private final ListEntriesQuery entries;

    public GlobalSearchInteractor(SearchNotesQuery notes, ListTicketsQuery tickets,
                                  GetKanbanBoardQuery kanban, ListDocumentsQuery documents,
                                  ListEntriesQuery entries) {
        this.notes = notes;
        this.tickets = tickets;
        this.kanban = kanban;
        this.documents = documents;
        this.entries = entries;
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
        Map<Integer, String> columnsById = columnNamesById();
        List<String> terms = terms(needle);
        for (KanbanCard c : kanban.cards())
            if (matches(terms, c))
                hits.add(new SearchHit("card", c.id(), blankOr(c.title(), "(sem título)"),
                        columnsById.getOrDefault(c.columnId(), ""), "/kanban?card=" + c.id()));
        for (DocFile d : documents.list(needle, null))
            hits.add(new SearchHit("document", d.id(), blankOr(d.name(), "(sem nome)"),
                    kindLabel(d), "/documentos?doc=" + d.id()));
        // Timesheet entries: the day leads the title so the date of every match is
        // visible in the overlay; the repo does case/accent folding and all terms.
        for (Entry e : entries.search(needle).stream().limit(ENTRY_HITS).toList())
            hits.add(new SearchHit("entry", e.id(),
                    Str.d(e.dia()) + " (" + Str.d3(e.dia()) + ") · " + excerpt(e.just()),
                    e.empty() ? "sem horário" : e.stamp() + " · " + e.dur(),
                    "/registros?dia=" + Str.iso(e.dia()) + "&entry=" + e.id()));
        return hits;
    }

    /** Cap of timesheet hits so the overlay stays responsive over big logs. */
    private static final int ENTRY_HITS = 25;

    /** Column names loaded once per search, keyed by column id. */
    private Map<Integer, String> columnNamesById() {
        Map<Integer, String> byId = new HashMap<>();
        for (KanbanColumn col : kanban.columns())
            byId.put(col.id(), col.name());
        return byId;
    }

    /** Lowercase, accent-free terms — mirrors {@code normalize} in web/src/pages/noteSearch.ts. */
    private static List<String> terms(String needle) {
        List<String> out = new ArrayList<>();
        for (String raw : needle.split("\\s+")) {
            String term = normalize(raw);
            if (!term.isEmpty()) out.add(term);
        }
        return out;
    }

    private static String normalize(String s) {
        String lowered = s.toLowerCase();
        return Normalizer.normalize(lowered, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
    }

    /** Every term must appear in the title or the body, case/accent insensitive. */
    private static boolean matches(List<String> terms, KanbanCard c) {
        String title = normalize(c.title() == null ? "" : c.title());
        String body = normalize(c.body() == null ? "" : c.body());
        for (String term : terms)
            if (!title.contains(term) && !body.contains(term)) return false;
        return true;
    }

    /** Human kind of the document from the stored content type / file name. */
    private static String kindLabel(DocFile d) {
        String ctype = d.ctype() == null ? "" : d.ctype();
        String name = d.name() == null ? "" : d.name().toLowerCase();
        if (ctype.startsWith("application/pdf") || name.endsWith(".pdf")) return "PDF";
        if (ctype.startsWith("application/vnd.openxmlformats-officedocument.wordprocessingml")
                || name.endsWith(".docx")) return "Word";
        if (ctype.startsWith("application/vnd.ms-excel")
                || ctype.startsWith("application/vnd.openxmlformats-officedocument.spreadsheetml")
                || name.endsWith(".xlsx") || name.endsWith(".xls")) return "Excel";
        if (ctype.startsWith("image/")) return "Imagem";
        if (ctype.startsWith("text/")) return "Texto";
        return ctype.isBlank() ? "" : ctype;
    }

    private static String statusLine(SupportTicket t) {
        StringJoiner j = new StringJoiner(" · ");
        j.add(t.status().label());
        if (t.system() != null && !t.system().isBlank()) j.add(t.system());
        return j.toString();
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
