package ponto.bootstrap;

import ponto.application.port.in.SearchProvider;
import ponto.application.port.in.documents.ListDocumentsQuery;
import ponto.application.port.in.kanban.GetKanbanBoardQuery;
import ponto.application.port.in.notes.SearchNotesQuery;
import ponto.application.port.in.timesheet.ListEntriesQuery;
import ponto.application.port.in.tickets.ListTicketsQuery;
import ponto.application.usecase.GlobalSearchInteractor;

/** Composition root for the unified cross-domain search context. */
final class SearchWiring {

    private final SearchProvider search;

    SearchWiring(SearchNotesQuery searchNotes, ListTicketsQuery listTickets,
                 GetKanbanBoardQuery getKanbanBoard, ListDocumentsQuery listDocuments,
                 ListEntriesQuery listEntries) {
        this.search = new GlobalSearchInteractor(searchNotes, listTickets, getKanbanBoard, listDocuments, listEntries);
    }

    SearchProvider search() { return search; }
}
