package ponto.application.port.in.tickets;

import ponto.domain.model.tickets.SupportTicket;
import ponto.domain.model.tickets.SupportTicketStatus;

import java.util.List;

public interface ListTicketsQuery {
    List<SupportTicket> list(String query, SupportTicketStatus status, String system);
    List<String> systems();
    SupportTicket byId(int id);
}
