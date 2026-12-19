package ponto.domain.model.graph;

/**
 * Uma aresta direcionada do grafo: {@code source} e {@code target} são chaves
 * de {@link GraphNode}; {@code kind} nomeia a relação
 * (wikilink|md|ticket-note|ticket-card|note-file|card-file|note-tag|doc-tag).
 */
public record GraphEdge(String source, String target, String kind) { }