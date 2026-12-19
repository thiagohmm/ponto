package ponto.domain.model.alerts;

import ponto.domain.exception.Bad;

/** Per-company alert rule thresholds, in days. */
public record AlertSettings(int ticketDays, int cardStuckDays, int blockDays) {

    public static AlertSettings defaults() { return new AlertSettings(7, 14, 3); }

    public static AlertSettings of(int ticketDays, int cardStuckDays, int blockDays) {
        check(ticketDays);
        check(cardStuckDays);
        check(blockDays);
        return new AlertSettings(ticketDays, cardStuckDays, blockDays);
    }

    private static void check(int days) {
        if (days < 1 || days > 365) throw new Bad("limiar de alertas fora do intervalo (1–365)");
    }
}