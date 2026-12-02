package ponto.application.port.in.notes;

import ponto.domain.model.Note;

public interface GetNoteQuery {
    Note byId(int id);
}
