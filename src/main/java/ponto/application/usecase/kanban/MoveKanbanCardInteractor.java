package ponto.application.usecase.kanban;

import ponto.application.port.in.kanban.MoveKanbanCardUseCase;
import ponto.application.port.out.KanbanRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.kanban.KanbanCard;
import java.util.function.IntSupplier;

public final class MoveKanbanCardInteractor implements MoveKanbanCardUseCase {
    private final KanbanRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public MoveKanbanCardInteractor(KanbanRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public KanbanCard execute(int id, int columnId, int position) {
        KanbanCard c = repo.moveCard(id, columnId, position);
        cache.invalidate(companyId.getAsInt(), CacheDomain.KANBAN, CacheDomain.DIARIO);
        return c;
    }
}
