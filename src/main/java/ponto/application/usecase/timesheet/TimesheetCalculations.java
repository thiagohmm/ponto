package ponto.application.usecase.timesheet;

import ponto.domain.exception.Bad;
import ponto.domain.exception.NeedConfirm;
import ponto.domain.model.common.Dur;
import ponto.domain.model.common.Parse;
import ponto.domain.model.common.Str;
import ponto.domain.model.timesheet.BankDay;
import ponto.domain.model.timesheet.BankPeriod;
import ponto.domain.model.timesheet.BankRules;
import ponto.domain.model.timesheet.BankSummary;
import ponto.domain.model.timesheet.DayClassification;
import ponto.domain.model.timesheet.Entry;
import ponto.domain.model.timesheet.EntryTotals;
import ponto.domain.model.timesheet.EntryWarn;
import ponto.domain.model.timesheet.Holidays;
import ponto.domain.model.timesheet.PeriodSaldo;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;

/** Package-private pure calculation helpers shared across timesheet use cases. */
final class TimesheetCalculations {
    private TimesheetCalculations() { }

    static EntryWarn inspect(Entry e, int skip, java.util.function.Function<LocalDate, List<Entry>> entriesOn) {
        if (!e.closed()) return EntryWarn.empty();
        int a = Str.tod(e.tin()), b = Str.tod(e.tout());
        if (a == b) return EntryWarn.same();
        boolean midnight = b < a;
        String midnightLabel = midnight ? Dur.hm(b - a + 1440) : "";
        LocalDateTime start = LocalDateTime.of(e.dia(), e.tin());
        LocalDateTime end = LocalDateTime.of(e.dia(), e.tout());
        if (!end.isAfter(start)) end = end.plusDays(1);
        for (int offset : new int[] {-1, 0, 1}) {
            for (Entry o : entriesOn.apply(e.dia().plusDays(offset))) {
                if (o.id() == skip || !o.closed()) continue;
                LocalDateTime oStart = LocalDateTime.of(o.dia(), o.tin());
                LocalDateTime oEnd = LocalDateTime.of(o.dia(), o.tout());
                if (!oEnd.isAfter(oStart)) oEnd = oEnd.plusDays(1);
                if (start.isBefore(oEnd) && oStart.isBefore(end))
                    return new EntryWarn(false, midnight, midnightLabel, o);
            }
        }
        return new EntryWarn(false, midnight, midnightLabel, null);
    }

    static void assertOk(Entry e, int skip, boolean confirmMidnight, boolean confirmOverlap,
                         java.util.function.Function<LocalDate, List<Entry>> entriesOn) {
        EntryWarn w = inspect(e, skip, entriesOn);
        if (w.sameTime()) throw new Bad("entrada = saída");
        if (w.midnight() && !confirmMidnight)
            throw new NeedConfirm("midnight", "cruza meia-noite (" + w.midnightLabel() + ")");
        if (w.overlap() != null && !confirmOverlap) {
            Entry o = w.overlap();
            throw new NeedConfirm("overlap",
                    "sobreposto a #" + o.id() + " " + o.stamp() + " (" + o.dur() + ")");
        }
    }

    static EntryTotals computeTotals(List<Entry> rows) {
        long mins = 0;
        int open = 0;
        for (Entry e : rows) {
            if (e.min() > 0) mins += e.min();
            if (!e.closed()) open++;
        }
        return new EntryTotals(mins, open);
    }

    static List<Entry> slice(List<Entry> rows, int n, int skip) {
        int from = Math.min(rows.size(), Math.max(0, skip));
        int to = Math.min(rows.size(), from + Math.max(0, n));
        return rows.subList(from, to);
    }

    static Map<LocalDate, Long> dayMins(List<Entry> rows) {
        Map<LocalDate, Long> m = new HashMap<>();
        for (Entry e : rows) if (e.closed() && e.min() > 0) m.merge(e.dia(), e.min(), Long::sum);
        return m;
    }

    static boolean like(String pattern, LocalDate d) {
        String iso = Str.iso(d);
        String p = pattern.replace("%", "");
        boolean a = pattern.startsWith("%"), b = pattern.endsWith("%");
        if (a && b) return iso.contains(p);
        if (b) return iso.startsWith(p);
        if (a) return iso.endsWith(p);
        return iso.equals(p);
    }

    static long computeSaldoBetween(LocalDate from, LocalDate to, LocalDate today, long daily, int tolerance,
                                    Map<LocalDate, Long> mins, Set<LocalDate> fl, Set<LocalDate> nm,
                                    Holidays calendar, Set<LocalDate> extraOff) {
        LocalDate end = to.isAfter(today) ? today : to;
        if (from.isAfter(end)) return 0;
        long sum = 0;
        for (LocalDate d = from; !d.isAfter(end); d = d.plusDays(1)) {
            long m = mins.getOrDefault(d, 0L);
            sum += BankRules.day(m, daily, tolerance, fl.contains(d), nm.contains(d),
                    !calendar.off(d, extraOff).isEmpty(), mins.containsKey(d));
        }
        return sum;
    }

    static long computeOvertime(String q, String filter, List<Entry> rows, LocalDate today, long daily, int tolerance,
                                Set<LocalDate> fl, Set<LocalDate> nm, Holidays calendar, Set<LocalDate> extraOff) {
        Map<LocalDate, Long> mins = dayMins(rows);
        Set<LocalDate> days = new HashSet<>();
        for (LocalDate d : mins.keySet()) if (!d.isAfter(today)) days.add(d);
        if (q == null || q.isBlank()) {
            String pattern = (filter == null || filter.isBlank()) ? "%" : Parse.like(filter).pattern();
            for (LocalDate d : fl) if (!d.isAfter(today) && like(pattern, d)) days.add(d);
        }
        long sum = 0;
        for (LocalDate d : days) {
            long m = mins.getOrDefault(d, 0L);
            sum += BankRules.day(m, daily, tolerance, fl.contains(d), nm.contains(d),
                    !calendar.off(d, extraOff).isEmpty(), mins.containsKey(d));
        }
        return sum;
    }

    /**
     * Balance of the accumulation period holding {@code ym}: the calendar block
     * for fixed periods, the whole history (first record until today) for the
     * continuous bank. The continuous bank never resets, so it has no days left
     * and no plan.
     */
    static BankSummary computeBank(BankPeriod period, YearMonth ym, LocalDate first, LocalDate today, int daily, int tolerance,
                                   Map<LocalDate, Long> mins, Set<LocalDate> fl, Set<LocalDate> nm,
                                   Holidays calendar, Set<LocalDate> extraOff) {
        LocalDate from, to;
        if (period == BankPeriod.CONTINUOUS) {
            from = first == null ? today : first;
            to = today;
        } else {
            from = period.blockStart(ym).atDay(1);
            to = period.blockEnd(ym).atEndOfMonth();
        }
        long saldo = computeSaldoBetween(from, to, today, daily, tolerance, mins, fl, nm, calendar, extraOff);
        int remaining = 0;
        if (period != BankPeriod.CONTINUOUS && !to.isBefore(today)) {
            LocalDate start = from.isAfter(today) ? from : today;
            for (LocalDate d = start; !d.isAfter(to); d = d.plusDays(1)) {
                if (fl.contains(d)) continue;
                if (!calendar.off(d, extraOff).isEmpty() && !nm.contains(d)) continue;
                remaining++;
            }
        }
        int planMins = 0;
        String planLabel = "";
        if (saldo != 0 && remaining > 0) {
            planMins = (int) Math.round(-saldo / (double) remaining);
            if (planMins == 0) planMins = saldo > 0 ? -1 : 1;
            long a = Math.abs(planMins);
            planLabel = a + (planMins < 0 ? " min a menos/dia" : " min a mais/dia");
        }
        return new BankSummary(ym, saldo, Dur.signed(saldo), daily, tolerance, remaining, planMins, planLabel,
                saldo < 0, period, period.blockLabel(ym), from, to);
    }

    static List<BankDay> computeBankDays(YearMonth ym, LocalDate today, Map<LocalDate, Long> mins,
                                         Set<LocalDate> fl, Set<LocalDate> nm, Holidays calendar, Set<LocalDate> extraOff) {
        LocalDate from = ym.atDay(1), to = ym.atEndOfMonth();
        if (from.isAfter(today)) return List.of();
        List<BankDay> out = new ArrayList<>(ym.lengthOfMonth());
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            boolean falta = fl.contains(d);
            boolean normal = nm.contains(d);
            Holidays.Off offRec = calendar.offRecord(d, extraOff);
            DayClassification dc = DayClassification.of(offRec, falta, normal);
            out.add(new BankDay(d, mins.getOrDefault(d, 0L), falta, normal, dc));
        }
        return List.copyOf(out);
    }

    /**
     * The last {@code n} accumulation periods ending at the block holding
     * {@code ym}; the continuous bank is a single period (first record until
     * today). Oldest first.
     */
    static List<PeriodSaldo> computePeriods(BankPeriod period, YearMonth ym, int n, LocalDate first, LocalDate today,
                                            int daily, int tolerance, Map<LocalDate, Long> mins, Set<LocalDate> fl, Set<LocalDate> nm,
                                            Holidays calendar, Set<LocalDate> extraOff) {
        if (period == BankPeriod.CONTINUOUS) {
            LocalDate from = first == null ? today : first;
            long saldo = computeSaldoBetween(from, today, today, daily, tolerance, mins, fl, nm, calendar, extraOff);
            return List.of(new PeriodSaldo(Str.iso(from), period.label(), from, today,
                    YearMonth.from(from), YearMonth.from(today), saldo));
        }
        List<PeriodSaldo> out = new ArrayList<>(n);
        YearMonth base = period.blockStart(ym);
        for (int i = n - 1; i >= 0; i--) {
            YearMonth start = base.minusMonths((long) i * period.months());
            YearMonth end = start.plusMonths(period.months() - 1L);
            long saldo = computeSaldoBetween(start.atDay(1), end.atEndOfMonth(), today, daily, tolerance,
                    mins, fl, nm, calendar, extraOff);
            out.add(new PeriodSaldo(Str.iso(start.atDay(1)), period.blockLabel(start), start.atDay(1),
                    end.atEndOfMonth(), start, end, saldo));
        }
        return List.copyOf(out);
    }
}
