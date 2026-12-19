package ponto.domain.model.alerts;

import ponto.domain.exception.Bad;

import java.util.Locale;

/** The kinds of alert the center can raise, with the label and severity shown in the UI. */
public enum AlertKind {
    TICKET_OLD("ticket-old", "Chamado antigo", "media"),
    CARD_OVERDUE("card-overdue", "Tarefa vencida", "alta"),
    CARD_STUCK("card-stuck", "Tarefa parada", "baixa"),
    BLOCK_OPEN("block-open", "Bloqueio aberto", "media"),
    BALANCE_NEGATIVE("balance-negative", "Saldo negativo", "alta"),
    SYNC_FAILED("sync-failed", "Falha de sincronização", "alta"),
    DOC_PENDING("doc-pending", "Documento pendente", "media");

    private final String code;
    private final String label;
    private final String severity;

    AlertKind(String code, String label, String severity) {
        this.code = code;
        this.label = label;
        this.severity = severity;
    }

    public String code() { return code; }
    public String label() { return label; }
    public String severity() { return severity; }

    /** Ordering weight: 0 = highest severity first (alta, media, baixa). */
    public int severityRank() {
        return switch (this) {
            case CARD_OVERDUE, BALANCE_NEGATIVE, SYNC_FAILED -> 0;
            case TICKET_OLD, BLOCK_OPEN, DOC_PENDING -> 1;
            case CARD_STUCK -> 2;
        };
    }

    /** Deserializes a code (settings/filters); unknown codes are refused. */
    public static AlertKind of(String code) {
        String raw = code == null ? "" : code.trim().toLowerCase(Locale.ROOT);
        for (AlertKind k : values()) if (k.code.equals(raw)) return k;
        throw new Bad("tipo de alerta inválido: " + code);
    }
}