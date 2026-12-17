package ponto.application.usecase.tickets;

import ponto.application.port.in.tickets.UpdateTicketUseCase;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.SupportTicketRepository;
import ponto.domain.exception.Bad;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.tickets.SupportTicket;
import ponto.domain.model.tickets.SupportTicketRules;
import ponto.domain.model.tickets.SupportTicketStatus;
import ponto.domain.model.common.Time;

import java.time.LocalDate;
import java.util.function.IntSupplier;

public final class UpdateTicketInteractor implements UpdateTicketUseCase {
    private final SupportTicketRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public UpdateTicketInteractor(SupportTicketRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public SupportTicket execute(int id, String code, String title, String url, String status,
                                 String system, String openedAt, String notes,
                                 Integer noteId, Integer kanbanCardId, int revision) {
        if (revision < 1) throw new Bad("revision obrigatória");
        String normCode = SupportTicketRules.normalizeCode(code);
        String normTitle = SupportTicketRules.normalizeTitle(title);
        String normUrl = SupportTicketRules.normalizeUrl(url);
        SupportTicketStatus normStatus = SupportTicketStatus.fromCode(status);
        String normSystem = SupportTicketRules.normalizeSystem(system);
        LocalDate normOpenedAt = SupportTicketRules.parseOpenedAt(openedAt, Time.today());
        String normNotes = SupportTicketRules.normalizeNotes(notes);
        Integer normNoteId = SupportTicketRules.normalizeOptionalId(noteId, "noteId");
        Integer normCardId = SupportTicketRules.normalizeOptionalId(kanbanCardId, "kanbanCardId");

        SupportTicket updated = repo.update(id, normCode, normTitle, normUrl, normStatus,
                normSystem, normOpenedAt, normNotes, normNoteId, normCardId, revision);
        cache.invalidate(companyId.getAsInt(), CacheDomain.TICKETS);
        return updated;
    }

    @Override
    public SupportTicket changeStatus(int id, String status, int revision) {
        if (revision < 1) throw new Bad("revision obrigatória");
        SupportTicketStatus normStatus = SupportTicketStatus.fromCode(status);
        SupportTicket updated = repo.updateStatus(id, normStatus, revision);
        cache.invalidate(companyId.getAsInt(), CacheDomain.TICKETS);
        return updated;
    }
}
