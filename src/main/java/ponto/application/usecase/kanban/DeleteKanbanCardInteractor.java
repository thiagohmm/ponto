package ponto.application.usecase.kanban;

import ponto.application.port.in.kanban.DeleteKanbanCardUseCase;
import ponto.application.port.out.AttachmentRepository;
import ponto.application.port.out.KanbanRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.TransactionPort;
import ponto.domain.model.common.CacheDomain;

import java.util.function.IntSupplier;

public final class DeleteKanbanCardInteractor implements DeleteKanbanCardUseCase {
    private final TransactionPort tx;
    private final KanbanRepository repo;
    private final AttachmentRepository attachments;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public DeleteKanbanCardInteractor(TransactionPort tx, KanbanRepository repo,
                                      AttachmentRepository attachments, ReadCachePort cache,
                                      IntSupplier companyId) {
        this.tx = tx;
        this.repo = repo;
        this.attachments = attachments;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public void execute(int id) {
        int cid = companyId.getAsInt();
        tx.executeVoid(() -> {
            repo.byId(id);
            attachments.scheduleCardDeletion(cid, id);
            repo.deleteCard(id);
        });
        cache.invalidate(cid, CacheDomain.KANBAN, CacheDomain.DIARIO, CacheDomain.TICKETS);
        attachments.kick();
    }
}
