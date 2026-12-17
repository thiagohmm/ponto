package ponto.application.usecase.kanban;

import ponto.application.port.in.kanban.CreateKanbanCardUseCase;
import ponto.application.port.out.KanbanRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.kanban.KanbanCard;
import java.util.function.IntSupplier;

public final class CreateKanbanCardInteractor implements CreateKanbanCardUseCase {
    private final KanbanRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public CreateKanbanCardInteractor(KanbanRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public KanbanCard execute(String title, String body, int columnId) {
        KanbanCard c = repo.createCard(title, body, columnId);
        cache.invalidate(companyId.getAsInt(), CacheDomain.KANBAN, CacheDomain.DIARIO);
        return c;
    }
}
