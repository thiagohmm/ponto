package ponto.domain.model.tickets;

import ponto.domain.exception.Bad;

/** Lifecycle status of a support ticket. */
public enum SupportTicketStatus {
    ABERTO("aberto", "Aberto", false),
    EM_ANDAMENTO("em_andamento", "Em andamento", false),
    AGUARDANDO("aguardando", "Aguardando", false),
    RESOLVIDO("resolvido", "Resolvido", true),
    FECHADO("fechado", "Fechado", true),
    ARQUIVADO("arquivado", "Arquivado", true);

    private final String code;
    private final String label;
    private final boolean closed;

    SupportTicketStatus(String code, String label, boolean closed) {
        this.code = code;
        this.label = label;
        this.closed = closed;
    }

    public String code() { return code; }
    public String label() { return label; }
    public boolean closed() { return closed; }

    public static SupportTicketStatus fromCode(String raw) {
        if (raw == null || raw.isBlank()) return ABERTO;
        String norm = raw.trim().toLowerCase();
        for (SupportTicketStatus s : values()) {
            if (s.code.equals(norm)) return s;
        }
        throw new Bad("status inválido: use aberto, em_andamento, aguardando, resolvido, fechado ou arquivado");
    }

    public static SupportTicketStatus fromFilter(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return fromCode(raw);
    }
}
