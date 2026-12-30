package com.suma.ticket;

import com.suma.audit.AuditService;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Records server-side ticket activity in the same transaction as the ticket change. */
@Component
public class TicketAuditListener {
    private final TicketRepository tickets;
    private final AuditService audit;

    public TicketAuditListener(TicketRepository tickets, AuditService audit) {
        this.tickets = tickets;
        this.audit = audit;
    }

    @EventListener
    public void record(TicketEvent event) {
        tickets.findById(event.ticketId()).ifPresent(ticket ->
                audit.logProjectAs(ticket.getProjectId(), event.actorId(), event.type(), "Ticket", ticket.getId(), null));
    }
}
