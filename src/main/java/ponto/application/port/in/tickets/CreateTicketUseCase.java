package ponto.application.port.in.tickets;

import ponto.domain.model.tickets.SupportTicket;

public interface CreateTicketUseCase {
    SupportTicket execute(String code, String title, String url, String status,
                          String system, String openedAt, String notes,
                          Integer noteId, Integer kanbanCardId);
}
