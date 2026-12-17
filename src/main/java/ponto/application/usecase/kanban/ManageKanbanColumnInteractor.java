package ponto.application.usecase.kanban;

import ponto.application.port.in.kanban.ManageKanbanColumnUseCase;
import ponto.application.port.out.AttachmentRepository;
import ponto.application.port.out.KanbanRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.TransactionPort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.kanban.KanbanCard;
import ponto.domain.model.kanban.KanbanColumn;

import java.util.function.IntSupplier;

public final class ManageKanbanColumnInteractor implements ManageKanbanColumnUseCase {
    private final TransactionPort tx;
    private final KanbanRepository repo;
    private final AttachmentRepository attachments;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public ManageKanbanColumnInteractor(TransactionPort tx, KanbanRepository repo,
                                        AttachmentRepository attachments, ReadCachePort cache,
                                        IntSupplier companyId) {
        this.tx = tx;
        this.repo = repo;
        this.attachments = attachments;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public KanbanColumn create(String name) {
        KanbanColumn c = repo.createColumn(name);
        cache.invalidate(companyId.getAsInt(), CacheDomain.KANBAN, CacheDomain.DIARIO);
        return c;
    }

    @Override
    public KanbanColumn update(int id, String name, Integer position) {
        KanbanColumn c = repo.updateColumn(id, name, position);
        cache.invalidate(companyId.getAsInt(), CacheDomain.KANBAN, CacheDomain.DIARIO);
        return c;
    }

    @Override
    public void delete(int id) {
        int cid = companyId.getAsInt();
        tx.executeVoid(() -> {
            for (KanbanCard card : repo.cards()) {
                if (card.columnId() == id) attachments.scheduleCardDeletion(cid, card.id());
            }
            repo.deleteColumn(id);
        });
        cache.invalidate(cid, CacheDomain.KANBAN, CacheDomain.DIARIO);
        attachments.kick();
    }

    @Override
    public void deleteOnly(int id) {
        repo.deleteColumn(id);
        cache.invalidate(companyId.getAsInt(), CacheDomain.KANBAN, CacheDomain.DIARIO);
    }
}
