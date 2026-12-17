package ponto.domain.model.diario;

/** Persisted daily digest summary generated from punches, notes and kanban activity. */
public record DayDigest(String diaIso, String summary, String facts, String model, String crea, String upd,
                        String factsHash) {
    public DayDigest(String diaIso, String summary, String facts, String model, String crea, String upd) {
        this(diaIso, summary, facts, model, crea, upd, "");
    }
}
