package ponto.application.port.in;

import ponto.domain.model.search.SearchHit;

import java.util.List;

/**
 * Unified cross-domain search. Drives the notes, support ticket, kanban-card
 * and document queries and flattens them into {@link SearchHit}s for the global
 * overlay.
 */
public interface SearchProvider {
    List<SearchHit> search(String query);
}
