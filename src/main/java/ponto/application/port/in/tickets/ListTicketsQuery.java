package ponto.application.port.in.tickets;

import ponto.domain.model.SupportTicket;
import ponto.domain.model.SupportTicketStatus;

import java.util.List;

public interface ListTicketsQuery {
    List<SupportTicket> list(String query, SupportTicketStatus status, String system);
    List<String> systems();
    SupportTicket byId(int id);
}
