package ponto.bootstrap;

import ponto.adapter.out.persistence.Db;

import ponto.application.port.in.tickets.*;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.SupportTicketRepository;
import ponto.application.usecase.tickets.*;

/** Composition root for the support tickets context. */
final class TicketsWiring {

    private final ListTicketsQuery listTickets;
    private final CreateTicketUseCase createTicket;
    private final UpdateTicketUseCase updateTicket;
    private final DeleteTicketUseCase deleteTicket;

    TicketsWiring(Db db, SupportTicketRepository repo, ReadCachePort cache) {
        this.listTickets = new ListTicketsInteractor(repo, cache, db::company);
        this.createTicket = new CreateTicketInteractor(repo, cache, db::company);
        this.updateTicket = new UpdateTicketInteractor(repo, cache, db::company);
        this.deleteTicket = new DeleteTicketInteractor(repo, cache, db::company);
    }

    ListTicketsQuery listTickets() { return listTickets; }
    CreateTicketUseCase createTicket() { return createTicket; }
    UpdateTicketUseCase updateTicket() { return updateTicket; }
    DeleteTicketUseCase deleteTicket() { return deleteTicket; }
}
