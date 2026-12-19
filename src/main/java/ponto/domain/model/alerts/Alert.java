package ponto.domain.model.alerts;

/**
 * One alert of the center. {@code key} is stable so the SPA can snooze it for
 * 24h; {@code route} is where a click navigates; {@code when} is the ISO date
 * of the event (empty when there is none) and orders the list.
 */
public record Alert(String key, AlertKind kind, String title, String detail, String route, String when) { }