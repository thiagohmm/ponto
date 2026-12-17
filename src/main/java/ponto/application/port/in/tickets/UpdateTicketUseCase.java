package ponto.application.port.in.tickets;

import ponto.domain.model.tickets.SupportTicket;

public interface UpdateTicketUseCase {
    SupportTicket execute(int id, String code, String title, String url, String status,
                          String system, String openedAt, String notes,
                          Integer noteId, Integer kanbanCardId, int revision);
    SupportTicket changeStatus(int id, String status, int revision);
}
