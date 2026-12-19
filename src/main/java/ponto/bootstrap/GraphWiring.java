package ponto.bootstrap;

import ponto.adapter.out.persistence.Db;
import ponto.application.port.in.graph.GetGraphQuery;
import ponto.application.port.out.GraphRepository;
import ponto.application.usecase.graph.GetGraphInteractor;

/** Composition root for the knowledge graph context. */
final class GraphWiring {

    private final GetGraphQuery getGraph;

    GraphWiring(Db db, GraphRepository repo) {
        this.getGraph = new GetGraphInteractor(repo, db::company);
    }

    GetGraphQuery getGraph() { return getGraph; }
}