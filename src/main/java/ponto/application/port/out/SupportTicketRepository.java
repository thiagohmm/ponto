package ponto.application.port.out;

import ponto.domain.model.tickets.SupportTicket;
import ponto.domain.model.tickets.SupportTicketStatus;

import java.time.LocalDate;
import java.util.List;

/** Outbound port for per-company support ticket persistence. */
public interface SupportTicketRepository {
    List<SupportTicket> list(String query, SupportTicketStatus status, String system);
    List<String> listSystems();
    SupportTicket byId(int id);
    SupportTicket create(String code, String title, String url, SupportTicketStatus status,
                         String system, LocalDate openedAt, String notes,
                         Integer noteId, Integer kanbanCardId);
    SupportTicket update(int id, String code, String title, String url, SupportTicketStatus status,
                         String system, LocalDate openedAt, String notes,
                         Integer noteId, Integer kanbanCardId, int revision);
    SupportTicket updateStatus(int id, SupportTicketStatus status, int revision);
    void delete(int id);
}
