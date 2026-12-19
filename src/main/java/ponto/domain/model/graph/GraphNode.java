package ponto.domain.model.graph;

/**
 * Um nó do grafo de conhecimento. A chave é estável e roteável:
 * {@code key = kind + ":" + id} — é o que a SPA usa para focus e navegação.
 */
public record GraphNode(String key, String kind, int id, String label) {

    public static GraphNode of(String kind, int id, String label) {
        return new GraphNode(kind + ":" + id, kind, id, label);
    }
}