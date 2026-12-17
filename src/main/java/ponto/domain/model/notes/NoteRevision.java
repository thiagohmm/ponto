package ponto.domain.model.notes;

/** A snapshot of a note taken at a past moment (see {@code note_revision}). */
public record NoteRevision(int id, int noteId, String title, String body, String created) { }
