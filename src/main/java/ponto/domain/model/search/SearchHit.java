package ponto.domain.model.search;

/**
 * One unified result of a cross-domain search (notes, support tickets, kanban
 * cards). The {@code route} is a client-side path the SPA navigates to (or a
 * hint for local-client domains); {@code subtitle} is the short context shown
 * beside the title.
 */
public record SearchHit(String kind, int id, String title, String subtitle, String route) {
}
