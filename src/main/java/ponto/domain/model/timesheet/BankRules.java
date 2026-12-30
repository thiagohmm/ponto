package ponto.domain.model.timesheet;

/** Pure daily balance policy, shared by all reports and clients. */
public final class BankRules {
    /** Default lateness tolerance, in minutes, when the company has none set. */
    public static final int TOLERANCE_MINS = 5;
    private BankRules() { }

    public static long day(long worked, long daily, boolean falta, boolean normal,
                           boolean off, boolean hasPunch) {
        return day(worked, daily, TOLERANCE_MINS, falta, normal, off, hasPunch);
    }

    /** Same, with the company's own tolerance instead of the default. */
    public static long day(long worked, long daily, int tolerance, boolean falta, boolean normal,
                           boolean off, boolean hasPunch) {
        if (falta) return worked - daily;
        if (!normal && off) return worked;
        if (!hasPunch) return 0;
        long raw = worked - daily;
        return Math.abs(raw) <= tolerance ? 0 : raw;
    }
}
