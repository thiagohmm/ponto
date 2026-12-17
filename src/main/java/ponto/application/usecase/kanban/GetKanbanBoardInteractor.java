package ponto.application.usecase.kanban;

import ponto.application.port.in.kanban.GetKanbanBoardQuery;
import ponto.application.port.out.KanbanRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.kanban.KanbanCard;
import ponto.domain.model.kanban.KanbanColumn;
import ponto.domain.model.common.Str;

import java.time.LocalDate;
import java.util.List;
import java.util.function.IntSupplier;

public final class GetKanbanBoardInteractor implements GetKanbanBoardQuery {
    private final KanbanRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public GetKanbanBoardInteractor(KanbanRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public List<KanbanColumn> columns() {
        return cache.get(companyId.getAsInt(), CacheDomain.KANBAN, "cols", () -> List.copyOf(repo.columns()));
    }

    @Override
    public List<KanbanCard> cards() {
        return cache.get(companyId.getAsInt(), CacheDomain.KANBAN, "cards", () -> List.copyOf(repo.cards()));
    }

    @Override public KanbanCard cardById(int id) { return repo.byId(id); }
    @Override public List<String> activityOn(LocalDate dia) { return repo.activityOn(Str.iso(dia)); }
}
