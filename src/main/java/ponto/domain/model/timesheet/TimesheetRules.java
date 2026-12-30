package ponto.domain.model.timesheet;

import ponto.domain.exception.Bad;
import ponto.domain.model.common.Parse;
import ponto.domain.model.company.Company;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** Pure domain parsing, formatting and schedule rules for timesheet configuration. */
public final class TimesheetRules {
    public static final int DEFAULT_DAILY_MINS = 8 * 60;
    public static final int TOLERANCE_MINS = BankRules.TOLERANCE_MINS;

    private TimesheetRules() { }

    public static int dailyMinutes(Company c) {
        try { return parseDailyMins(c.daily()); }
        catch (Bad e) { return DEFAULT_DAILY_MINS; }
    }

    /** The company's lateness tolerance, in minutes; blank or invalid falls back to the default. */
    public static int toleranceMinutes(Company c) {
        try { return parseToleranceMins(c.tolerance()); }
        catch (Bad e) { return TOLERANCE_MINS; }
    }

    public static String dailyLabel(int mins) {
        String v = String.format(Locale.ROOT, "%.2f", mins / 60.0);
        if (v.endsWith("00")) v = v.substring(0, v.length() - 3);
        else if (v.endsWith("0")) v = v.substring(0, v.length() - 1);
        return v;
    }

    public static List<LocalDate> offDates(String raw) { return offDates(raw, s -> { }); }

    public static List<LocalDate> offDates(String raw, Consumer<String> bad) {
        List<LocalDate> r = new ArrayList<>();
        if (raw == null || raw.isBlank() || raw.equals("-")) return r;
        for (String s : raw.split("[;, ]+")) {
            if (s.isBlank()) continue;
            try { r.add(Parse.date(s)); }
            catch (Bad ignored) { bad.accept(s); }
        }
        return r;
    }

    public static int parseDailyMins(String raw) {
        if (raw == null || raw.isBlank() || raw.equals("-")) return DEFAULT_DAILY_MINS;
        String s = raw.trim().replace(',', '.');
        int mins;
        if (s.contains(":")) {
            String[] p = s.split(":");
            if (p.length != 2) throw new Bad("jornada: '" + raw + "'");
            int h = Integer.parseInt(p[0].trim());
            int m = Integer.parseInt(p[1].trim());
            if (m >= 60) throw new Bad("jornada: '" + raw + "'");
            mins = h * 60 + m;
        } else {
            double v;
            try { v = Double.parseDouble(s); }
            catch (NumberFormatException e) { throw new Bad("jornada: '" + raw + "'"); }
            if (v < 0) throw new Bad("jornada: '" + raw + "'");
            mins = (int) Math.round(v * 60.0);
        }
        if (mins < 30 || mins > 24 * 60) throw new Bad("jornada: '" + raw + "'");
        return mins;
    }

    /** Tolerance is whole minutes; blank or "-" keeps the default. */
    public static int parseToleranceMins(String raw) {
        if (raw == null || raw.isBlank() || raw.equals("-")) return TOLERANCE_MINS;
        int mins;
        try { mins = Integer.parseInt(raw.trim()); }
        catch (NumberFormatException e) { throw new Bad("tolerância: '" + raw + "'"); }
        if (mins < 0 || mins > 24 * 60) throw new Bad("tolerância: '" + raw + "'");
        return mins;
    }

    public static LocalDate parseDate(String raw, LocalDate fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        return Parse.date(raw);
    }

    public static LocalTime parseTime(String raw) {
        if (raw == null || raw.isBlank() || raw.equals("-")) return null;
        return Parse.time(raw);
    }

    public static String maskDbUrl(String url) {
        if (url == null || url.isBlank() || !url.startsWith("jdbc:")) return url;
        String core = url;
        String params = "";
        int q = url.indexOf('?');
        if (q >= 0) { core = url.substring(0, q); params = url.substring(q); }
        int at = core.lastIndexOf('@');
        if (at >= 0) core = "jdbc:postgresql://***@" + core.substring(at + 1);
        StringBuilder masked = new StringBuilder(core);
        if (!params.isEmpty()) {
            StringBuilder p = new StringBuilder();
            for (String pair : params.substring(1).split("&")) {
                int eq = pair.indexOf('=');
                String key = eq < 0 ? pair : pair.substring(0, eq);
                String val = eq < 0 ? "" : pair.substring(eq + 1);
                p.append(p.isEmpty() ? '?' : '&').append(key).append('=').append(key.equalsIgnoreCase("password") ? "***" : val);
            }
            masked.append(p);
        }
        return masked.toString();
    }
}
