package ponto.domain.model.timesheet;

import ponto.domain.exception.Bad;

import java.time.YearMonth;

/**
 * How a company's hours bank accumulates.
 *
 * <p>{@link #CONTINUOUS} keeps a single running balance since the first
 * record — it never resets. The fixed periods reset at the start of each
 * calendar block: bimonthly runs jan–feb / mar–abr …, quarterly jan–mar …,
 * semiannual jan–jun / jul–dec and annual is the calendar year.</p>
 */
public enum BankPeriod {
    CONTINUOUS("continuous", "contínuo", 0),
    MONTHLY("monthly", "mensal", 1),
    BIMONTHLY("bimonthly", "bimestral", 2),
    QUARTERLY("quarterly", "trimestral", 3),
    SEMIANNUAL("semiannual", "semestral", 6),
    ANNUAL("annual", "anual", 12);

    private static final String[] MONTHS = {
        "jan", "fev", "mar", "abr", "mai", "jun", "jul", "ago", "set", "out", "nov", "dez",
    };

    private final String wire;
    private final String label;
    private final int months;

    BankPeriod(String wire, String label, int months) {
        this.wire = wire;
        this.label = label;
        this.months = months;
    }

    /** The value stored on the company and sent on the wire. */
    public String wire() { return wire; }

    /** Portuguese label used in the UI ("bimestral", "contínuo" …). */
    public String label() { return label; }

    /** Block size in months; 0 for the continuous bank (no blocks). */
    public int months() { return months; }

    /** Parses the wire value; blank or "-" means {@link #CONTINUOUS}. */
    public static BankPeriod parse(String s) {
        if (s == null || s.isBlank() || "-".equals(s)) return CONTINUOUS;
        for (BankPeriod p : values()) if (p.wire.equals(s)) return p;
        throw new Bad("período do banco de horas inválido: " + s
                + " — use continuous, monthly, bimonthly, quarterly, semiannual ou annual");
    }

    /** First month of the calendar block containing {@code ym}. */
    public YearMonth blockStart(YearMonth ym) {
        if (months == 0) return ym;
        return YearMonth.of(ym.getYear(), (ym.getMonthValue() - 1) / months * months + 1);
    }

    /** Last month of the calendar block containing {@code ym}. */
    public YearMonth blockEnd(YearMonth ym) {
        return months == 0 ? ym : blockStart(ym).plusMonths(months - 1L);
    }

    /**
     * Short label of the block containing {@code ym}: "set/26" monthly,
     * "set–out/26" bimonthly, "2026" annual; empty for the continuous bank.
     */
    public String blockLabel(YearMonth ym) {
        if (months == 0) return "";
        YearMonth s = blockStart(ym);
        String yy = String.format("%02d", s.getYear() % 100);
        if (months == 12) return String.valueOf(s.getYear());
        String from = MONTHS[s.getMonthValue() - 1];
        if (months == 1) return from + "/" + yy;
        return from + "–" + MONTHS[blockEnd(ym).getMonthValue() - 1] + "/" + yy;
    }
}