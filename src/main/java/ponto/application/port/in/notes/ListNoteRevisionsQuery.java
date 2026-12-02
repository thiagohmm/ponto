package ponto.application.port.in.notes;

import ponto.domain.model.NoteRevision;
import java.util.List;

public interface ListNoteRevisionsQuery {
    List<NoteRevision> list(int noteId);
    NoteRevision byId(int noteId, int revId);
}
