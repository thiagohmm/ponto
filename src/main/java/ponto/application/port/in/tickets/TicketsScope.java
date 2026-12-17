package ponto.application.port.in.tickets;

/** Inbound ports for the support tickets context. */
public interface TicketsScope {
    ListTicketsQuery listTickets();
    CreateTicketUseCase createTicket();
    UpdateTicketUseCase updateTicket();
    DeleteTicketUseCase deleteTicket();
}
