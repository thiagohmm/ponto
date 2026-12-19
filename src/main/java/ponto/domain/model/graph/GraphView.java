package ponto.domain.model.graph;

import java.util.List;

/**
 * Recorte do grafo enviado à SPA: nós, arestas e o aviso de truncamento
 * quando o corte por grau descartou nós. Listas imutáveis.
 */
public record GraphView(List<GraphNode> nodes, List<GraphEdge> edges, boolean truncated) {
    public GraphView {
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
    }
}