package ponto.application.port.in.notes;

import ponto.domain.model.notes.Note;

public interface GetNoteQuery {
    Note byId(int id);
}
