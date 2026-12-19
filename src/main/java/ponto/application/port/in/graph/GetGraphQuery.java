package ponto.application.port.in.graph;

import ponto.domain.model.graph.GraphView;
import java.util.Set;

/** Devolve o grafo de conhecimento da empresa ativa, filtrado por kinds. */
public interface GetGraphQuery {
    GraphView execute(Set<String> kinds, int limit);
}