package ponto.domain.model.tickets;

import ponto.domain.exception.Bad;
import ponto.domain.model.common.Time;
import ponto.domain.model.timesheet.TimesheetRules;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDate;

/** Pure validation and normalization rules for support tickets (no DB or framework dependencies). */
public final class SupportTicketRules {

    public static final int MAX_CODE = 60;
    public static final int MAX_TITLE = 200;
    public static final int MAX_URL = 2000;
    public static final int MAX_SYSTEM = 80;
    public static final int MAX_NOTES = 4000;

    private SupportTicketRules() {}

    public static String normalizeTitle(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) throw new Bad("título do chamado obrigatório");
        if (s.length() > MAX_TITLE) throw new Bad("título muito longo (máximo " + MAX_TITLE + " caracteres)");
        return s;
    }

    public static String normalizeUrl(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) throw new Bad("link (URL) do chamado obrigatório");
        if (s.length() > MAX_URL) throw new Bad("link muito longo (máximo " + MAX_URL + " caracteres)");
        URI uri;
        try {
            uri = new URI(s);
        } catch (URISyntaxException e) {
            throw new Bad("link inválido: informe uma URL completa começando com http:// ou https://");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new Bad("link deve começar com http:// ou https://");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new Bad("link inválido: informe o endereço completo (ex: https://suporte.empresa.com/INC-123)");
        }
        return s;
    }

    public static String normalizeCode(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.length() > MAX_CODE) throw new Bad("código muito longo (máximo " + MAX_CODE + " caracteres)");
        return s;
    }

    public static String normalizeSystem(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.length() > MAX_SYSTEM) throw new Bad("sistema/categoria muito longo (máximo " + MAX_SYSTEM + " caracteres)");
        return s;
    }

    public static String normalizeNotes(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.length() > MAX_NOTES) throw new Bad("observações muito longas (máximo " + MAX_NOTES + " caracteres)");
        return s;
    }

    public static LocalDate parseOpenedAt(String raw, LocalDate fallback) {
        if (raw == null || raw.isBlank()) return fallback != null ? fallback : Time.today();
        LocalDate parsed = TimesheetRules.parseDate(raw.trim(), null);
        if (parsed == null) throw new Bad("data de abertura inválida: use YYYY-MM-DD ou dd/mm/yyyy");
        return parsed;
    }

    public static Integer normalizeOptionalId(Integer id, String field) {
        if (id == null) return null;
        if (id < 1) throw new Bad(field + " inválido");
        return id;
    }
}
