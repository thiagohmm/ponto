package ponto.application.usecase.kanban;

import ponto.application.port.in.kanban.BlockKanbanCardUseCase;
import ponto.application.port.out.KanbanRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.kanban.KanbanCard;
import java.util.function.IntSupplier;

public final class BlockKanbanCardInteractor implements BlockKanbanCardUseCase {
    private final KanbanRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public BlockKanbanCardInteractor(KanbanRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public KanbanCard block(int id, String kind, String reason) {
        KanbanCard c = repo.blockCard(id, kind, reason);
        cache.invalidate(companyId.getAsInt(), CacheDomain.KANBAN, CacheDomain.DIARIO);
        return c;
    }

    @Override
    public KanbanCard unblock(int id) {
        KanbanCard c = repo.unblockCard(id);
        cache.invalidate(companyId.getAsInt(), CacheDomain.KANBAN, CacheDomain.DIARIO);
        return c;
    }
}
