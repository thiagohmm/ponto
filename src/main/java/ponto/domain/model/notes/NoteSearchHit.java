package ponto.domain.model.notes;

/** Vector similarity hit for semantic note search. */
public record NoteSearchHit(int id, double distance) { }
