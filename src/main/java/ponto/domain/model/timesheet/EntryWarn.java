package ponto.domain.model.timesheet;

/** Inspection result for a candidate punch entry (same time, midnight crossing, overlap). */
public record EntryWarn(boolean sameTime, boolean midnight, String midnightLabel, Entry overlap) {
    public static EntryWarn empty() { return new EntryWarn(false, false, "", null); }
    public static EntryWarn same() { return new EntryWarn(true, false, "", null); }
}
