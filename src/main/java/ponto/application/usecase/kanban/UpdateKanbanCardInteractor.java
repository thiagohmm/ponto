package ponto.application.usecase.kanban;

import ponto.application.port.in.kanban.UpdateKanbanCardUseCase;
import ponto.application.port.out.KanbanRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.kanban.KanbanCard;
import java.util.function.IntSupplier;

public final class UpdateKanbanCardInteractor implements UpdateKanbanCardUseCase {
    private final KanbanRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public UpdateKanbanCardInteractor(KanbanRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public KanbanCard execute(int id, String title, String body, String done, String due, String project, int revision) {
        String validatedDue = KanbanCard.checkDue(due);
        String validatedProject = KanbanCard.checkProject(project);
        KanbanCard c = repo.updateCard(id, title, body, done, validatedDue, validatedProject, revision);
        cache.invalidate(companyId.getAsInt(), CacheDomain.KANBAN, CacheDomain.DIARIO, CacheDomain.TICKETS);
        return c;
    }
}
