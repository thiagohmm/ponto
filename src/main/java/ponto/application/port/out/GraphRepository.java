package ponto.application.port.out;

import ponto.domain.model.graph.GraphView;
import java.util.Set;

/** Carrega o recorte do grafo de conhecimento de uma empresa. */
public interface GraphRepository {
    GraphView load(int companyId, Set<String> kinds, int limit);
}