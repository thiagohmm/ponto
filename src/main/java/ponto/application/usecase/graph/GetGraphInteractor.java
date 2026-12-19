package ponto.application.usecase.graph;

import ponto.application.port.in.graph.GetGraphQuery;
import ponto.application.port.out.GraphRepository;
import ponto.domain.exception.Bad;
import ponto.domain.model.graph.GraphView;
import java.util.Set;
import java.util.function.IntSupplier;

/**
 * Valida o pedido (kinds conhecidos, limit em 50..1000) e delega a carga
 * ao repositório. Limit ≤ 0 cai no default de 500.
 */
public final class GetGraphInteractor implements GetGraphQuery {

    public static final Set<String> ALL_KINDS = Set.of(
            "note", "card", "ticket", "doc", "note-file", "card-file", "tag", "doc-tag");
    static final int MIN_LIMIT = 50;
    static final int MAX_LIMIT = 1000;
    static final int DEFAULT_LIMIT = 500;

    private final GraphRepository repo;
    private final IntSupplier companyId;

    public GetGraphInteractor(GraphRepository repo, IntSupplier companyId) {
        this.repo = repo;
        this.companyId = companyId;
    }

    @Override
    public GraphView execute(Set<String> kinds, int limit) {
        Set<String> wanted = (kinds == null || kinds.isEmpty()) ? ALL_KINDS : Set.copyOf(kinds);
        for (String k : wanted) {
            if (!ALL_KINDS.contains(k)) throw new Bad("tipo de nó inválido: " + k);
        }
        int capped = limit <= 0 ? DEFAULT_LIMIT : Math.min(MAX_LIMIT, Math.max(MIN_LIMIT, limit));
        return repo.load(companyId.getAsInt(), wanted, capped);
    }
}