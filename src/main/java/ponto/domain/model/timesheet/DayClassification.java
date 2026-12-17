package ponto.domain.model.timesheet;

/**
 * Typed classification of a calendar day (analysis A2).
 *
 * The kind is only for presentation: the label and the work policy come from
 * this record, so callers never re-parse the calendar's text to decide how a
 * day counts. The wire name ({@code WORK -> "work"}) is kept stable for the
 * JSON/HTTP contract.
 */
public record DayClassification(DayKind kind, String label, boolean workDay) {

    public enum DayKind {
        WORK("work", "dia útil"),
        WEEKEND("weekend", "fim de semana"),
        HOLIDAY("holiday", "feriado"),
        OPTIONAL("optional", "opcional"),
        OWN_OFF("off", "sua folga"),
        FALTA("falta", "falta");

        private final String wire;
        private final String label;

        DayKind(String wire, String label) { this.wire = wire; this.label = label; }

        /** Wire name used in JSON/UI (kept stable). */
        public String wire() { return wire; }
        public String label() { return label; }
    }

    /** Wire name used in JSON/UI (kept stable). */
    public String wire() { return kind.wire(); }

    /**
     * Classify a day from the calendar's structured record. The flag rules:
     * falta always wins, then a manual "normal" mark makes the day work-like,
     * then the calendar day off.
     */
    public static DayClassification of(Holidays.Off off, boolean falta, boolean normal) {
        if (falta) return new DayClassification(DayKind.FALTA, "falta", false);
        if (normal) return new DayClassification(DayKind.WORK, "marcado normal", true);
        if (off == null) return new DayClassification(DayKind.WORK, "dia útil", true);
        return switch (off.kind()) {
            case FIM_DE_SEMANA -> new DayClassification(DayKind.WEEKEND, "fim de semana", false);
            case FERIADO -> new DayClassification(DayKind.HOLIDAY, off.text(), false);
            case FACULTATIVO -> new DayClassification(DayKind.OPTIONAL, off.text(), false);
            case SUA_FOLGA -> new DayClassification(DayKind.OWN_OFF, off.text(), false);
        };
    }
}
