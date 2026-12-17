package ponto.domain.model.tickets;

import java.time.LocalDate;

/** One tracked support ticket link belonging to a company, optionally linked to a note or kanban card. */
public record SupportTicket(
        int id,
        String code,
        String title,
        String url,
        SupportTicketStatus status,
        String system,
        LocalDate openedAt,
        String notes,
        Integer noteId,
        String noteTitle,
        Integer kanbanCardId,
        String kanbanCardTitle,
        int revision,
        String crea,
        String upd
) {}
