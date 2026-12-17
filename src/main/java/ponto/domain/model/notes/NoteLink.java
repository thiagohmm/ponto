package ponto.domain.model.notes;

/** A link from one note to another: a wikilink or a markdown link. */
public record NoteLink(int sourceId, int targetId, String kind) { }
