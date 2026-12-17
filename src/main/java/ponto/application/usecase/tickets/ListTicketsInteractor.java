package ponto.application.usecase.tickets;

import ponto.application.port.in.tickets.ListTicketsQuery;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.SupportTicketRepository;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.tickets.SupportTicket;
import ponto.domain.model.tickets.SupportTicketStatus;

import java.util.List;
import java.util.function.IntSupplier;

public final class ListTicketsInteractor implements ListTicketsQuery {
    private final SupportTicketRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public ListTicketsInteractor(SupportTicketRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public List<SupportTicket> list(String query, SupportTicketStatus status, String system) {
        boolean unfiltered = (query == null || query.isBlank()) && status == null && (system == null || system.isBlank());
        if (unfiltered) {
            return cache.get(companyId.getAsInt(), CacheDomain.TICKETS, "all",
                    () -> List.copyOf(repo.list(null, null, null)));
        }
        return repo.list(query, status, system);
    }

    @Override
    public List<String> systems() {
        return cache.get(companyId.getAsInt(), CacheDomain.TICKETS, "systems",
                () -> List.copyOf(repo.listSystems()));
    }

    @Override
    public SupportTicket byId(int id) {
        return repo.byId(id);
    }
}
