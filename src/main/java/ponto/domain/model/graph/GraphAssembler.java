package ponto.domain.model.graph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Poda determinística do grafo bruto: deduplica, descarta arestas órfãs e,
 * quando há nós a mais, mantém os de maior grau (empate → ordem lexicográfica
 * de {@code key}), refiltrando as arestas. Sem estado, sem I/O.
 */
public final class GraphAssembler {

    private GraphAssembler() { }

    public static GraphView assemble(List<GraphNode> nodes, List<GraphEdge> edges, int limit) {
        Map<String, GraphNode> byKey = new LinkedHashMap<>();
        for (GraphNode n : nodes) byKey.putIfAbsent(n.key(), n);

        Set<String> seenEdges = new HashSet<>();
        List<GraphEdge> kept = new ArrayList<>();
        for (GraphEdge e : edges) {
            if (!byKey.containsKey(e.source()) || !byKey.containsKey(e.target())) continue;
            if (seenEdges.add(e.source() + '\u0000' + e.target() + '\u0000' + e.kind())) kept.add(e);
        }

        List<GraphNode> finalNodes = new ArrayList<>(byKey.values());
        boolean truncated = false;
        if (finalNodes.size() > limit) {
            truncated = true;
            Map<String, Integer> degree = new HashMap<>();
            for (GraphEdge e : kept) {
                degree.merge(e.source(), 1, Integer::sum);
                degree.merge(e.target(), 1, Integer::sum);
            }
            finalNodes.sort(Comparator
                    .comparingInt((GraphNode n) -> -degree.getOrDefault(n.key(), 0))
                    .thenComparing(GraphNode::key));
            finalNodes = new ArrayList<>(finalNodes.subList(0, limit));
            Set<String> keepKeys = new HashSet<>();
            for (GraphNode n : finalNodes) keepKeys.add(n.key());
            List<GraphEdge> refiltered = new ArrayList<>();
            for (GraphEdge e : kept) {
                if (keepKeys.contains(e.source()) && keepKeys.contains(e.target())) refiltered.add(e);
            }
            kept = refiltered;
        }
        return new GraphView(finalNodes, kept, truncated);
    }
}