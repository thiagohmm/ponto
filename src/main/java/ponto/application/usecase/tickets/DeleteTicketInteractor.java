package ponto.application.usecase.tickets;

import ponto.application.port.in.tickets.DeleteTicketUseCase;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.SupportTicketRepository;
import ponto.domain.model.common.CacheDomain;

import java.util.function.IntSupplier;

public final class DeleteTicketInteractor implements DeleteTicketUseCase {
    private final SupportTicketRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public DeleteTicketInteractor(SupportTicketRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public void execute(int id) {
        repo.delete(id);
        cache.invalidate(companyId.getAsInt(), CacheDomain.TICKETS);
    }
}
