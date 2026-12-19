package ponto.domain.model.alerts;

import ponto.domain.model.kanban.KanbanBlock;
import ponto.domain.model.kanban.KanbanCard;
import ponto.domain.model.tickets.SupportTicket;
import ponto.domain.model.timesheet.HomeView;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/**
 * Pure alert rules — no framework, no database. Each rule answers "is this
 * record an alert today?"; the interactor composes them into the view.
 */
public final class AlertRules {

    private AlertRules() { }

    /** Same rule as KanbanStore.normalizeName, duplicated on purpose in the domain. */
    public static boolean isDoneColumn(String name) {
        if (name == null) return false;
        return name.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").equals("feito");
    }

    /** Active ticket (aberto/em_andamento/aguardando) opened at least {@code days} days ago. */
    public static boolean ticketOld(SupportTicket t, LocalDate today, int days) {
        if (t == null || t.status() == null || t.status().closed() || t.openedAt() == null) return false;
        return ChronoUnit.DAYS.between(t.openedAt(), today) >= days;
    }

    /** Card with a due date before today, outside a done column. */
    public static boolean cardOverdue(KanbanCard c, boolean doneColumn, LocalDate today) {
        if (c == null || doneColumn || c.due() == null || c.due().isEmpty()) return false;
        try { return LocalDate.parse(c.due()).isBefore(today); }
        catch (DateTimeParseException e) { return false; }
    }

    /** Card untouched for {@code days} days: not done, not blocked, upd on/before the threshold. */
    public static boolean cardStuck(KanbanCard c, boolean doneColumn, LocalDate today, int days) {
        if (c == null || doneColumn || c.blocked()) return false;
        LocalDate upd = day(c.upd());
        return upd != null && !upd.isAfter(today.minusDays(days));
    }

    /** Block episode open for {@code days} days or more. */
    public static boolean blockOpen(KanbanBlock b, LocalDate today, int days) {
        if (b == null || !b.open()) return false;
        LocalDate crea = day(b.crea());
        return crea != null && !crea.isAfter(today.minusDays(days));
    }

    /** The month balance is negative (flag already computed by GET /api/home). */
    public static boolean balanceNegative(HomeView h) {
        return h != null && h.bankNeg();
    }

    /** The yyyy-MM-dd prefix of a "yyyy-MM-dd HH:mm..." stamp, or null. */
    private static LocalDate day(String stamp) {
        if (stamp == null || stamp.length() < 10) return null;
        try { return LocalDate.parse(stamp.substring(0, 10)); }
        catch (DateTimeParseException e) { return null; }
    }
}