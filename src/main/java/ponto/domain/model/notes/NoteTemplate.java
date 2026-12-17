package ponto.domain.model.notes;

/** A reusable markdown template for new notes, per company. */
public record NoteTemplate(int id, String name, String body, String created) { }
